package ru.vzljot.platform.identity;

import static org.assertj.core.api.Assertions.*;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false", "app.security.secure-cookie=false"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthenticationIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "auth_test_" + UUID.randomUUID().toString().replace("-", "");
    static final String PASSWORD = "Original-test-password-2026";
    static final String NEW_PASSWORD = "Replacement-test-password-2026";
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired Environment environment;
    @Autowired MutableClock clock;
    @Autowired IdentityService identity;
    @Autowired LoginSourceThrottle sourceThrottle;
    @Autowired LoginThrottleProperties throttleProperties;
    UUID userId;
    String username;
    String base;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @BeforeEach
    void prepare() {
        clock.set(Instant.parse("2026-09-24T00:00:00Z"));
        jdbc.update("DELETE FROM login_source_throttle");
        base = "http://127.0.0.1:" + environment.getProperty("local.server.port");
        userId = UUID.randomUUID(); username = "auth_" + userId;
        jdbc.update("""
                INSERT INTO app_user(id, username, display_name, password_hash, force_password_change,
                  password_changed_at, created_at, updated_at)
                VALUES (?, ?, 'Auth test', ?, false, now(), now(), now())
                """, userId, username, encoder.encode(PASSWORD));
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'VIEWER',now())", userId);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    class Browser implements AutoCloseable {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        Browser() throws Exception { request("GET", "/api/v1/session", null, false); }
        String cookie(String name) { return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name)).map(c -> c.getValue()).findFirst().orElse(null); }
        HttpResponse<String> request(String method, String path, Object body, boolean csrf) throws Exception {
            return request(method, path, body, csrf, "Auth integration test");
        }
        HttpResponse<String> request(String method, String path, Object body, boolean csrf, String agent) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create(base + path)).header("User-Agent", agent);
            if (csrf && cookie("XSRF-TOKEN") != null) builder.header("X-XSRF-TOKEN", cookie("XSRF-TOKEN"));
            builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
            if (body != null) builder.header("Content-Type", "application/json");
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
        HttpResponse<String> login(String password) throws Exception { return request("POST", "/api/v1/session/login", Map.of("username", username, "password", password), true); }
        public void close() { client.close(); }
    }
    int failures() { return jdbc.queryForObject("SELECT failed_login_count FROM app_user WHERE id=?", Integer.class, userId); }
    int audits(String outcome) { return jdbc.queryForObject("SELECT count(*) FROM login_audit WHERE username_attempted=? AND outcome=?", Integer.class, username, outcome); }
    String code(HttpResponse<String> response) { return json.readTree(response.body()).path("code").asText(); }
    void forced() { jdbc.update("UPDATE app_user SET force_password_change=true WHERE id=?", userId); }

    @Test void rejectsCommitCountsAuditAndLockWithoutExtension() throws Exception {
        try (var browser = new Browser()) {
            for (int i = 1; i <= 5; i++) { assertThat(browser.login("wrong").statusCode()).isEqualTo(401); assertThat(failures()).isEqualTo(i); }
            assertThat(audits("FAILED_PASSWORD")).isEqualTo(4); assertThat(audits("LOCKED")).isEqualTo(1);
            var until = jdbc.queryForObject("SELECT locked_until FROM app_user WHERE id=?", java.sql.Timestamp.class, userId).toInstant();
            assertThat(until).isEqualTo(clock.instant().plus(Duration.ofMinutes(15)));
            clock.advance(Duration.ofMinutes(1));
            var locked = browser.login(PASSWORD);
            assertThat(locked.statusCode()).isEqualTo(429); assertThat(code(locked)).isEqualTo("ACCOUNT_TEMPORARILY_LOCKED");
            assertThat(audits("FAILED_LOCKED")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT locked_until FROM app_user WHERE id=?", java.sql.Timestamp.class, userId).toInstant()).isEqualTo(until);
            assertThat(browser.cookie("VZLJOT_SESSION")).isNull();
            clock.set(until);
            assertThat(browser.login("wrong").statusCode()).isEqualTo(401); assertThat(failures()).isEqualTo(1);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200); assertThat(failures()).isZero();
            assertThat(audits("SUCCEEDED")).isEqualTo(1);
        }
    }

    @Test void unknownDisabledAndOversizedMetadataAreAudited() throws Exception {
        try (var browser = new Browser()) {
            var unknown = "missing_" + UUID.randomUUID();
            var response = browser.request("POST", "/api/v1/session/login", Map.of("username", unknown, "password", "wrong"), true, "x".repeat(1500));
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(jdbc.queryForObject("SELECT length(user_agent) FROM login_audit WHERE username_attempted=?", Integer.class, unknown)).isEqualTo(500);
            jdbc.update("UPDATE app_user SET enabled=false WHERE id=?", userId);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(401); assertThat(audits("FAILED_DISABLED")).isEqualTo(1);
            assertThat(browser.request("POST", "/api/v1/session/login", Map.of("username", "x".repeat(121), "password", "wrong"), true).statusCode()).isEqualTo(422);
        }
    }

    @Test void concurrentFailuresSerializeAndNeverLoseThreshold() throws Exception {
        var ready = new CountDownLatch(8); var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = new ArrayList<Future<Integer>>();
            for (int i=0;i<8;i++) results.add(pool.submit(() -> {
                try (var browser = new Browser()) { ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue(); return browser.login("wrong").statusCode(); }
            }));
            try { assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); } finally { start.countDown(); }
            var statuses = new ArrayList<Integer>();
            for (var result : results) statuses.add(result.get(30, TimeUnit.SECONDS));
            assertThat(statuses).containsOnly(401,429);
            assertThat(Collections.frequency(statuses,401)).isEqualTo(5);
            assertThat(Collections.frequency(statuses,429)).isEqualTo(3);
            assertThat(failures()).isEqualTo(5); assertThat(audits("LOCKED")).isEqualTo(1);
        }
    }

    @Test void forcedUsersIncludingAdminsCannotBypassApiButMayLogout() throws Exception {
        forced();
        try (var viewer = new Browser()) {
            assertThat(viewer.login(PASSWORD).statusCode()).isEqualTo(200);
            var denied = viewer.request("GET", "/api/v1/devices", null, false);
            assertThat(denied.statusCode()).isEqualTo(403);
            assertThat(code(denied)).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        }
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',now())", userId);
        try (var browser = new Browser()) {
            var login = browser.login(PASSWORD);
            assertThat(login.statusCode()).isEqualTo(200);
            assertThat(json.readTree(login.body()).path("forcePasswordChange").asBoolean()).isTrue();
            for (var path : List.of("/api/v1/search?q=1102", "/api/v1/devices", "/api/v1/administration/integration-health", "/api/v1/saved-views?resourceType=DEVICES", "/actuator/metrics", "/actuator/metrics/vzljot.pilot.refresh.snapshot.age")) {
                var response = browser.request("GET",path,null,false);
                assertThat(response.statusCode()).isEqualTo(403); assertThat(code(response)).isEqualTo("PASSWORD_CHANGE_REQUIRED");
            }
            var proof = browser.request("POST","/api/v1/session/reauthenticate",Map.of("password",PASSWORD,"action","test"),true);
            assertThat(proof.statusCode()).isEqualTo(403); assertThat(code(proof)).isEqualTo("PASSWORD_CHANGE_REQUIRED");
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(403);
            assertThat(browser.request("GET","/api/v1/session",null,false).statusCode()).isEqualTo(200);
            assertThat(browser.request("GET","/actuator/health",null,false).statusCode()).isEqualTo(200);
            assertThat(browser.request("POST","/api/v1/session/logout",null,true).statusCode()).isEqualTo(204);
            assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(401);
        }
    }

    @Test void diagnosticMetricsRequireAdministratorSessionAndLogoutRevokesAccess() throws Exception {
        try (var browser = new Browser()) {
            assertThat(browser.request("GET", "/actuator/metrics", null, false).statusCode()).isEqualTo(401);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            assertThat(browser.request("GET", "/actuator/metrics", null, false).statusCode()).isEqualTo(403);
            assertThat(browser.request("GET", "/actuator/metrics/vzljot.pilot.refresh.snapshot.age", null, false).statusCode()).isEqualTo(403);
            assertThat(browser.request("GET", "/actuator/metrics/vzljot.inventory.attempts", null, false).statusCode()).isEqualTo(403);
            assertThat(browser.request("POST", "/api/v1/session/logout", null, true).statusCode()).isEqualTo(204);
            jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',now())", userId);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            var names = browser.request("GET", "/actuator/metrics", null, false);
            assertThat(names.statusCode()).isEqualTo(200);
            assertThat(names.body()).contains("vzljot.pilot.refresh.snapshot.age");
            assertThat(names.body()).contains("vzljot.inventory.diagnostics.available","vzljot.inventory.attempts");
            var inventory=browser.request("GET", "/actuator/metrics/vzljot.inventory.monitored", null, false);
            assertThat(inventory.statusCode()).isEqualTo(200);
            assertThat(json.readTree(inventory.body()).path("measurements").get(0).path("value").asDouble()).isZero();
            var age = browser.request("GET", "/actuator/metrics/vzljot.pilot.refresh.snapshot.age", null, false);
            assertThat(age.statusCode()).isEqualTo(200);
            assertThat(json.readTree(age.body()).path("name").asText()).isEqualTo("vzljot.pilot.refresh.snapshot.age");
            assertThat(browser.request("POST", "/api/v1/session/logout", null, true).statusCode()).isEqualTo(204);
            assertThat(browser.request("GET", "/actuator/metrics", null, false).statusCode()).isEqualTo(401);
            assertThat(browser.request("GET", "/actuator/metrics/vzljot.inventory.attempts", null, false).statusCode()).isEqualTo(401);
        }
    }

    @Test void passwordChangeIsAtomicRotatesCookieAndRevokesEveryOldSession() throws Exception {
        forced();
        try (var first = new Browser(); var second = new Browser()) {
            assertThat(first.login(PASSWORD).statusCode()).isEqualTo(200);
            assertThat(second.login(PASSWORD).statusCode()).isEqualTo(200);
            var old = first.cookie("VZLJOT_SESSION");
            var changed = first.request("POST","/api/v1/session/change-password",Map.of("currentPassword",PASSWORD,"newPassword",NEW_PASSWORD),true);
            assertThat(changed.statusCode()).isEqualTo(200);
            assertThat(json.readTree(changed.body()).path("forcePasswordChange").asBoolean()).isFalse();
            assertThat(first.cookie("VZLJOT_SESSION")).isNotEqualTo(old);
            assertThat(first.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(200);
            assertThat(second.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(401);
            assertThat(identity.authenticate(old)).isEmpty();
            assertThat(audits("PASSWORD_CHANGED")).isEqualTo(1);
            assertThat(second.login(PASSWORD).statusCode()).isEqualTo(401);
            assertThat(second.login(NEW_PASSWORD).statusCode()).isEqualTo(200);
        }
    }

    @Test void wrongPasswordOrCsrfDoesNotChangePasswordOrSession() throws Exception {
        forced();
        try (var browser = new Browser()) {
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            var token = browser.cookie("VZLJOT_SESSION");
            var body = Map.of("currentPassword",PASSWORD,"newPassword",NEW_PASSWORD);
            assertThat(browser.request("POST","/api/v1/session/change-password",body,false).statusCode()).isEqualTo(403);
            assertThat(browser.request("POST","/api/v1/session/change-password",Map.of("currentPassword","wrong","newPassword",NEW_PASSWORD),true).statusCode()).isEqualTo(401);
            assertThat(browser.cookie("VZLJOT_SESSION")).isEqualTo(token);
            assertThat(identity.authenticate(token).orElseThrow().forcePasswordChange()).isTrue();
            assertThat(audits("PASSWORD_CHANGED")).isZero();
        }
    }

    @Test void idleAndAbsoluteExpiryAndDisabledUsersRejectCookies() throws Exception {
        try (var browser = new Browser()) {
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            clock.advance(Duration.ofMinutes(30));
            assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(401);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            for(int i=0;i<35;i++) { clock.advance(Duration.ofMinutes(20)); assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(200); }
            clock.advance(Duration.ofMinutes(20));
            assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(401);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            jdbc.update("UPDATE app_user SET enabled=false WHERE id=?",userId);
            assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(401);
        }
    }

    @Test void roleAndCsrfBoundariesRemainEnforced() throws Exception {
        try(var browser = new Browser()) {
            assertThat(browser.request("POST","/api/v1/session/login",Map.of("username",username,"password",PASSWORD),false).statusCode()).isEqualTo(403);
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            assertThat(browser.request("GET","/api/v1/devices",null,false).statusCode()).isEqualTo(200);
            var denied=browser.request("GET","/api/v1/administration/integration-health",null,false);
            assertThat(denied.statusCode()).isEqualTo(403); assertThat(code(denied)).isEqualTo("ACCESS_DENIED");
            assertThat(browser.request("POST","/api/v1/session/logout",null,false).statusCode()).isEqualTo(403);
        }
    }

    @Test void databaseFailureRollsBackCounterAndPasswordChange() throws Exception {
        // Force an unexpected audit failure after mutations, proving no broad noRollbackFor policy.
        jdbc.execute("ALTER TABLE login_audit ADD CONSTRAINT fail_this_test CHECK (username_attempted <> '"+username+"')");
        try {
            assertThatThrownBy(() -> identity.login(username,"wrong","test","test")).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(failures()).isZero();
            // Authentication rollback cannot refund a reserved source attempt.
            assertThat(jdbc.queryForObject("SELECT attempt_count FROM login_source_throttle", Integer.class)).isEqualTo(1);
        } finally { jdbc.execute("ALTER TABLE login_audit DROP CONSTRAINT fail_this_test"); }
        try (var browser = new Browser()) {
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            var token=browser.cookie("VZLJOT_SESSION");
            var principal=identity.authenticate(token).orElseThrow();
            jdbc.execute("ALTER TABLE login_audit ADD CONSTRAINT fail_change_test CHECK (username_attempted <> '"+username+"' OR outcome <> 'PASSWORD_CHANGED')");
            try {
                assertThatThrownBy(() -> identity.changePassword(principal,PASSWORD,NEW_PASSWORD,token,"test","test"))
                        .isInstanceOf(org.springframework.dao.DataAccessException.class);
                assertThat(identity.authenticate(token)).isPresent();
                assertThat(encoder.matches(PASSWORD,jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?",String.class,userId))).isTrue();
            } finally { jdbc.execute("ALTER TABLE login_audit DROP CONSTRAINT fail_change_test"); }
        }
    }

    @Test void sourceBudgetIncludesUnknownDisabledAndSuccessfulAttemptsAndExpiresExactly() {
        var address = "192.0.2.41";
        assertThat(identity.login(username, PASSWORD, address, "test").user().userId()).isEqualTo(userId);
        jdbc.update("UPDATE app_user SET enabled=false WHERE id=?", userId);
        assertThatThrownBy(() -> identity.login(username, PASSWORD, address, "test"))
                .isInstanceOfSatisfying(ru.vzljot.platform.common.ApiException.class,
                        error -> assertThat(error.code()).isEqualTo("INVALID_CREDENTIALS"));
        for (int i = 2; i < throttleProperties.maxAttempts(); i++) {
            var name = "missing_source_" + i;
            assertThatThrownBy(() -> identity.login(name, "wrong", address, "test"))
                    .isInstanceOfSatisfying(ru.vzljot.platform.common.ApiException.class,
                            error -> assertThat(error.code()).isEqualTo("INVALID_CREDENTIALS"));
        }
        var expiry = clock.instant().plus(throttleProperties.window());
        jdbc.update("UPDATE app_user SET enabled=true WHERE id=?", userId);
        clock.advance(Duration.ofSeconds(1));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> identity.login(username, PASSWORD, address, "test"))
                    .isInstanceOfSatisfying(ru.vzljot.platform.common.ApiException.class,
                            error -> assertThat(error.code()).isEqualTo("LOGIN_SOURCE_THROTTLED"));
        }
        assertThat(audits("FAILED_SOURCE_THROTTLED")).isEqualTo(2);
        assertThat(failures()).isZero();
        assertThat(jdbc.queryForObject("SELECT window_expires_at FROM login_source_throttle", java.sql.Timestamp.class).toInstant()).isEqualTo(expiry);
        assertThat(identity.login(username, PASSWORD, "192.0.2.42", "test").user().userId()).isEqualTo(userId);
        clock.set(expiry);
        assertThat(identity.login(username, PASSWORD, address, "test").user().userId()).isEqualTo(userId);
    }

    @Test void concurrentUsernamesCannotExceedTheSharedSourceBudget() throws Exception {
        var address = "192.0.2.43";
        var hash = ru.vzljot.platform.common.Sha256.hex(address);
        jdbc.update("INSERT INTO login_source_throttle VALUES (?, ?, ?)", hash,
                java.sql.Timestamp.from(clock.instant().plus(throttleProperties.window())), throttleProperties.maxAttempts() - 2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = new ArrayList<Future<String>>();
            for (int i = 0; i < 8; i++) {
                var name = "source_concurrent_" + UUID.randomUUID();
                results.add(pool.submit(() -> {
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    try { identity.login(name, "wrong", address, "test"); return "UNEXPECTED_SUCCESS"; }
                    catch (ru.vzljot.platform.common.ApiException error) { return error.code(); }
                }));
            }
            start.countDown();
            var codes = new ArrayList<String>();
            for (var result : results) codes.add(result.get(30, TimeUnit.SECONDS));
            assertThat(Collections.frequency(codes, "INVALID_CREDENTIALS")).isEqualTo(2);
            assertThat(Collections.frequency(codes, "LOGIN_SOURCE_THROTTLED")).isEqualTo(6);
        }
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM login_source_throttle WHERE source_hash=?", Integer.class, hash)).isEqualTo(throttleProperties.maxAttempts());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_audit WHERE ip_address=? AND outcome='FAILED_SOURCE_THROTTLED'", Integer.class, address)).isEqualTo(6);
    }

    @Test void httpThrottleReturns429WithoutCreatingSessionOrChangingAccountCounter() throws Exception {
        var hash = ru.vzljot.platform.common.Sha256.hex("127.0.0.1");
        jdbc.update("INSERT INTO login_source_throttle VALUES (?, ?, ?)", hash,
                java.sql.Timestamp.from(clock.instant().plus(throttleProperties.window())), throttleProperties.maxAttempts());
        try (var browser = new Browser()) {
            var response = browser.login(PASSWORD);
            assertThat(response.statusCode()).isEqualTo(429);
            assertThat(code(response)).isEqualTo("LOGIN_SOURCE_THROTTLED");
            assertThat(browser.cookie("VZLJOT_SESSION")).isNull();
            assertThat(failures()).isZero();
            assertThat(audits("FAILED_SOURCE_THROTTLED")).isEqualTo(1);
        }
    }

    @Test void throttleSurvivesServiceRecreationAndCleanupPreservesLiveWindows() {
        var address = "192.0.2.44";
        for (int i = 0; i < throttleProperties.maxAttempts(); i++) assertThat(sourceThrottle.reserve(address)).isTrue();
        var recreated = new LoginSourceThrottle(jdbc, throttleProperties, clock);
        assertThat(recreated.reserve(address)).isFalse();
        clock.advance(throttleProperties.window().minusSeconds(1));
        sourceThrottle.cleanup();
        assertThat(recreated.reserve(address)).isFalse();
        clock.advance(Duration.ofSeconds(1));
        sourceThrottle.cleanup();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM login_source_throttle", Integer.class)).isZero();
        assertThat(recreated.reserve(address)).isTrue();
    }

    @Test void invalidThrottleConfigurationCannotDisableProtection() {
        assertThatThrownBy(() -> new LoginThrottleProperties(0, Duration.ofMinutes(5))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginThrottleProperties(60, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LoginThrottleProperties(60, Duration.ofDays(2))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void compromisedPasswordChangePreservesOldSessionPasswordAndForcedRotation() throws Exception {
        forced();
        try (var browser = new Browser()) {
            assertThat(browser.login(PASSWORD).statusCode()).isEqualTo(200);
            var token = browser.cookie("VZLJOT_SESSION");
            var beforeHash = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?", String.class, userId);
            var rejected = browser.request("POST", "/api/v1/session/change-password",
                    Map.of("currentPassword", PASSWORD, "newPassword", "123456789012"), true);
            assertThat(rejected.statusCode()).isEqualTo(422);
            assertThat(code(rejected)).isEqualTo("PASSWORD_COMPROMISED");
            assertThat(rejected.body()).doesNotContain("123456789012", PASSWORD);
            assertThat(browser.cookie("VZLJOT_SESSION")).isEqualTo(token);
            assertThat(identity.authenticate(token).orElseThrow().forcePasswordChange()).isTrue();
            assertThat(jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?", String.class, userId)).isEqualTo(beforeHash);
            assertThat(audits("PASSWORD_CHANGED")).isZero();
            var unicode = "Северный лес 🍃 открытая тропа 2026";
            var changed = browser.request("POST", "/api/v1/session/change-password",
                    Map.of("currentPassword", PASSWORD, "newPassword", unicode), true);
            assertThat(changed.statusCode()).isEqualTo(200);
            assertThat(identity.authenticate(token)).isEmpty();
            assertThat(encoder.matches(unicode, jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id=?", String.class, userId))).isTrue();
        }
    }

    @TestConfiguration
    static class ClockConfiguration {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
    }
    static class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());
        void set(Instant value) { now.set(value); }
        void advance(Duration duration) { now.updateAndGet(value -> value.plus(duration)); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant(),zone); }
        public Instant instant() { return now.get(); }
    }
}
