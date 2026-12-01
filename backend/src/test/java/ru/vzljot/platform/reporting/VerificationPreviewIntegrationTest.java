package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
    "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VerificationPreviewIntegrationTest {
    private static final String SCHEMA = "verification_preview_" + UUID.randomUUID().toString().replace("-", "");
    private static final String PATH = "/api/v1/bulk-verification-preview";
    private static final String JOBS = "/api/v1/bulk-verification-jobs";
    @Autowired JdbcTemplate jdbc;
    @Autowired VerificationPreviewJobs jobs;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @AfterAll void cleanup() { jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    @Test
    void classifiesRowsAndBindsHashesToTheUploadAndObservedInventory() throws Exception {
        jdbc.update("UPDATE vz_device_ref SET name='Pump, A', serial='AB0007', next_verification_date='2027-05-01' WHERE external_device_id=1101");
        jdbc.update("UPDATE vz_device_ref SET name='Pump B', serial='АВ0007' WHERE external_device_id=1102");
        byte[] csv = ("\uFEFFname;serial;date\r\n\"Pump,\r\nA\";А В 0007;1.5.27\r\n"
            + "Unknown;AB0007;02.05.2027\r\nMissing;AB9999;01.05.2027\r\n"
            + "Invalid;AB0007;31.02.2027\r\n").getBytes(StandardCharsets.UTF_8);
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        Supplier<MockHttpServletRequestBuilder> upload = () -> post(PATH).param("separator", "semicolon").param("hasHeader", "true")
            .contentType("text/csv").content(csv);
        mvc.perform(upload.get().with(user("viewer")).with(csrf())).andExpect(status().isForbidden());
        var authorized = user("report-fixture").authorities(new SimpleGrantedAuthority("verification.bulk"));
        mvc.perform(upload.get().with(authorized)).andExpect(status().isForbidden());
        var result = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.sourceSha256").value(Sha256.hex(csv)))
            .andExpect(jsonPath("$.counts.VALID").value(1)).andExpect(jsonPath("$.counts.MISSING").value(1))
            .andExpect(jsonPath("$.counts.AMBIGUOUS").value(1)).andExpect(jsonPath("$.counts.INVALID").value(1))
            .andExpect(jsonPath("$.rows[0].reason").value("UNCHANGED"))
            .andExpect(jsonPath("$.rows[0].device.serial").value("AB0007"))
            .andExpect(jsonPath("$.rows[1].row").value(4)).andReturn().getResponse().getContentAsString();
        var repeated = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(repeated).path("previewSha256")).isEqualTo(json.readTree(result).path("previewSha256"));
        assertThat(jdbc.queryForObject("SELECT next_verification_date FROM vz_device_ref WHERE external_device_id=1101",
            LocalDate.class)).isEqualTo(LocalDate.of(2027, 5, 1));
        jdbc.update("UPDATE vz_device_ref SET next_verification_date='2027-05-02' WHERE external_device_id=1101");
        var newer = mvc.perform(upload.get().with(authorized).with(csrf())).andExpect(status().isOk())
            .andExpect(jsonPath("$.rows[0].reason").value("READY")).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(newer).path("previewSha256")).isNotEqualTo(json.readTree(result).path("previewSha256"));
        byte[] duplicate = "\"Pump, A\",AB0007,1.5.27\n\"Pump, A\",АВ0007,2.5.27\n".getBytes(StandardCharsets.UTF_8);
        mvc.perform(post(PATH).contentType("text/csv").content(duplicate).with(authorized).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.counts.INVALID").value(2))
            .andExpect(jsonPath("$.rows[0].reason").value("DUPLICATE_DEVICE_IN_UPLOAD"));
    }

    @Test
    void retainsImmutableOwnerScopedPreviewsAndPurgesOnlyExpiredPayloads() throws Exception {
        var owner = authentication(createActor("preview-owner"));
        var other = authentication(createActor("other-preview-owner"));
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        byte[] csv = "Equipment,not-listed,1.5.27\r\nSecond,also-unlisted,2.5.27\r\n"
            .getBytes(StandardCharsets.UTF_8);
        Supplier<MockHttpServletRequestBuilder> upload = () -> post(JOBS).header("Idempotency-Key", "retry-key")
            .contentType("text/csv").content(csv).with(owner).with(csrf());

        var created = mvc.perform(upload.get()).andExpect(status().isCreated())
            .andExpect(jsonPath("$.sourceSha256").value(Sha256.hex(csv)))
            .andExpect(jsonPath("$.totalRows").value(2)).andReturn().getResponse();
        var id = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
        var jobPath = JOBS + "/" + id;
        assertThat(created.getHeader("Location")).isEqualTo(jobPath);
        mvc.perform(upload.get()).andExpect(status().isCreated())
            .andExpect(content().json(created.getContentAsString()));
        mvc.perform(upload.get().param("hasHeader", "true")).andExpect(status().isConflict());
        mvc.perform(get(JOBS).with(owner)).andExpect(jsonPath("$[0].id").value(id.toString()));
        mvc.perform(get(jobPath + "/rows").with(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.counts.MISSING").value(2))
            .andExpect(jsonPath("$.previewSha256").value(json.readTree(created.getContentAsString()).path("previewSha256").asText()));
        mvc.perform(get(jobPath + "/source").with(owner)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(header().string("X-Artifact-SHA256", Sha256.hex(csv))).andExpect(content().bytes(csv));
        mvc.perform(get(JOBS).with(other)).andExpect(content().json("[]"));
        for (String suffix : new String[]{"", "/rows", "/source"}) {
            mvc.perform(get(jobPath + suffix).with(other)).andExpect(status().isNotFound());
        }

        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_preview_job SET total_rows=1 WHERE id=?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bulk_verification_preview_payload SET preview_json='{}' WHERE job_id=?", id))
            .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM bulk_verification_preview_payload WHERE job_id=?", id))
            .isInstanceOf(DataAccessException.class);

        var expired = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO bulk_verification_preview_job (id,owner_id,request_key,request_sha256,source_sha256,
                preview_sha256,payload_sha256,format,has_header,separator,total_rows,created_at,retain_until)
            SELECT ?,owner_id,'expired',request_sha256,source_sha256,preview_sha256,payload_sha256,format,
                has_header,separator,total_rows,now()-interval '2 days',now()-interval '1 day'
            FROM bulk_verification_preview_job WHERE id=?
            """, expired, id);
        jdbc.update("""
            INSERT INTO bulk_verification_preview_payload (job_id,source_bytes,preview_json)
            SELECT ?,source_bytes,preview_json FROM bulk_verification_preview_payload WHERE job_id=?
            """, expired, id);
        var expiredPath = JOBS + "/" + expired;
        mvc.perform(get(expiredPath + "/rows").with(owner)).andExpect(status().isGone());
        mvc.perform(get(expiredPath + "/source").with(owner)).andExpect(status().isGone());
        jobs.purgeExpired();
        assertThat(jdbc.queryForList("SELECT job_id FROM bulk_verification_preview_payload", UUID.class)).containsExactly(id);
        mvc.perform(get(expiredPath).with(owner)).andExpect(status().isOk());
        mvc.perform(get(jobPath + "/source").with(owner)).andExpect(content().bytes(csv));
    }

    private UsernamePasswordAuthenticationToken createActor(String username) {
        var userId = UUID.randomUUID();
        var session = UUID.randomUUID();
        var role = RoleCode.REPORT_MANAGER;
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,?,'unused',false,now(),now(),now())
            """, userId, username, username);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,?,now())", userId, role.name());
        jdbc.update("""
            INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at)
            VALUES (?,?,?,now(),now(),now()+interval '1 hour',now()+interval '2 hours')
            """, session, Sha256.hex(session.toString()), userId);
        return UsernamePasswordAuthenticationToken.authenticated(
            new AuthenticatedUser(userId, session, username, username, Set.of(role), role.permissions(), false),
            null, role.permissions().stream().map(SimpleGrantedAuthority::new).toList());
    }
}
