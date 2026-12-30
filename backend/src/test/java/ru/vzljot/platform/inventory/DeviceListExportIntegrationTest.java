package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;

@SpringBootTest(properties = {"app.exports.worker-enabled=false", "app.bootstrap-admin.enabled=false",
        "spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named = "TEST_POSTGRES_URL", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities = "inventory.read")
class DeviceListExportIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA = "device_xlsx_test_" + UUID.randomUUID().toString().replace("-", "");
    static final UUID USER = UUID.randomUUID();
    @Autowired JdbcTemplate jdbc;
    @Autowired DeviceListExportService service;
    @Autowired WebApplicationContext context;

    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getenv("TEST_POSTGRES_URL") + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_POSTGRES_USER", "vzljot_app"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD", "vzljot_dev_only"));
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
    }

    @BeforeAll void seedUser() {
        jdbc.update("""
                INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
                VALUES (?,'device-xlsx-test','Test','unused',false,now(),now(),now())
                """, USER);
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'VIEWER',now())", USER);
    }

    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA " + SCHEMA + " CASCADE"); }

    private AuthenticatedUser actor() {
        return new AuthenticatedUser(USER, UUID.randomUUID(), "device-xlsx-test", "Test",
                Set.of(RoleCode.VIEWER), RoleCode.VIEWER.permissions(), false);
    }

    @Test void workbookMatchesFilteredSnapshotAndAuditsHash() throws Exception {
        var conflict = service.create(null, null, null, "MULTIPLE", "name", "asc", actor());
        assertThat(conflict.rows()).isEqualTo(1);
        assertThat(conflict.filename()).matches("devices-\\d{8}T\\d{6}Z.xlsx");
        assertThat(conflict.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(conflict.content())));
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(conflict.content()))) {
            var sheet = book.getSheet("Приборы");
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).contains("Локальный снимок");
            assertThat(sheet.getRow(4).getCell(8).getStringCellValue()).isEqualTo("attachment_count");
            assertThat(sheet.getRow(5).getCell(8).getNumericCellValue()).isEqualTo(2);
            assertThat(sheet.getLastRowNum()).isEqualTo(5);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event WHERE event_type='DEVICE_LIST_EXPORT_DOWNLOADED'", Long.class)).isPositive();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event o JOIN change_event e ON (o.payload->>'changeEventId')::uuid=e.id
                WHERE e.event_type='DEVICE_LIST_EXPORT_DOWNLOADED'
                """, Long.class)).isPositive();
    }

    @Test void formulaLookingNamesRemainTextAndAllRowsAreExported() throws Exception {
        var id = jdbc.queryForObject("SELECT id FROM vz_device_ref WHERE active ORDER BY id LIMIT 1", UUID.class);
        jdbc.update("UPDATE vz_device_ref SET name='=HYPERLINK(\"http://invalid\")' WHERE id=?", id);
        var result = service.create(null, null, null, null, null, null, actor());
        assertThat(result.rows()).isEqualTo(4);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(result.content()))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(8);
            var names = List.of(5, 6, 7, 8).stream().map(row -> sheet.getRow(row).getCell(2)).toList();
            assertThat(names).anySatisfy(cell -> {
                assertThat(cell.getCellType()).isEqualTo(CellType.STRING);
                assertThat(cell.getStringCellValue()).startsWith("=HYPERLINK");
            });
            assertThat(names).allSatisfy(cell -> assertThat(cell.getCellType()).isEqualTo(CellType.STRING));
        }
    }

    @Test void workbookUsesTheSameInclusiveVerificationRangeAndUnknownDatePredicate() throws Exception {
        var target=jdbc.queryForObject("SELECT next_verification_date::text FROM vz_device_ref WHERE next_verification_date IS NOT NULL ORDER BY next_verification_date LIMIT 1",String.class);
        var result=service.create(null,null,null,null,null,null,actor(),target,target,null);
        long count=jdbc.queryForObject("SELECT count(*) FROM vz_device_ref WHERE active AND next_verification_date=?::date",Long.class,target);
        assertThat(result.rows()).isEqualTo(count);
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(result.content()))) {
            for(int i=5;i<5+result.rows();i++) assertThat(book.getSheet("Приборы").getRow(i).getCell(7).getStringCellValue()).isEqualTo(target);
        }
        var missing=service.create(null,null,null,null,null,null,actor(),null,null,"MISSING");
        assertThat(missing.rows()).isEqualTo(jdbc.queryForObject("SELECT count(*) FROM vz_device_ref WHERE active AND next_verification_date IS NULL",Integer.class));
    }

    @Test void emptyFilterStillProducesAReadableScopedWorkbook() throws Exception {
        var result = service.create("no-device-can-match-this-query", null, null, null, null, null, actor());
        assertThat(result.rows()).isZero();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(result.content()))) {
            assertThat(book.getSheetAt(0).getRow(4).getCell(0).getStringCellValue()).isEqualTo("device_id");
            assertThat((Object) book.getSheetAt(0).getRow(5)).isNull();
        }
    }

    @Test void selectedWorkbookContainsExactlyActiveIdsAndRejectsStaleSelection() throws Exception {
        var ids = jdbc.queryForList("SELECT id FROM vz_device_ref WHERE active ORDER BY id LIMIT 2", UUID.class);
        var result = service.createSelected(ids.reversed(), actor());
        assertThat(result.rows()).isEqualTo(2);
        assertThat(result.filename()).startsWith("devices-selected-");
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(result.content()))) {
            var sheet = book.getSheetAt(0);
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).contains("Выбранные приборы");
            assertThat(sheet.getLastRowNum()).isEqualTo(6);
            assertThat(Set.of(UUID.fromString(sheet.getRow(5).getCell(0).getStringCellValue()),
                    UUID.fromString(sheet.getRow(6).getCell(0).getStringCellValue()))).containsExactlyInAnyOrderElementsOf(ids);
        }
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM change_event WHERE event_type='DEVICE_LIST_EXPORT_DOWNLOADED'
                  AND metadata->>'selectionHash' IS NOT NULL AND metadata->>'sha256'=?
                """, Long.class, result.sha256())).isEqualTo(1);
        var before = jdbc.queryForObject("SELECT count(*) FROM change_event", Long.class);
        assertThatThrownBy(() -> service.createSelected(List.of(ids.get(0), UUID.randomUUID()), actor()))
                .isInstanceOf(ru.vzljot.platform.common.ApiException.class)
                .hasMessageContaining("Обновите список");
        assertThatThrownBy(() -> service.createSelected(List.of(ids.get(0), ids.get(0)), actor()))
                .isInstanceOf(ru.vzljot.platform.common.ApiException.class)
                .hasMessageContaining("разных приборов");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM change_event", Long.class)).isEqualTo(before);
    }

    @Test @WithAnonymousUser void endpointRequiresAuthenticationAndRejectsConflictingFilters() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(get("/api/v1/devices/export.xlsx")).andExpect(status().isUnauthorized());
        var token = UsernamePasswordAuthenticationToken.authenticated(actor(), null,
                List.of(new SimpleGrantedAuthority("inventory.read")));
        mvc.perform(get("/api/v1/devices/export.xlsx").with(authentication(token))
                .param("attached", "true").param("attachmentState", "MULTIPLE"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/devices/export.xlsx").with(authentication(token))
                .param("attachmentState", "MULTIPLE"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists("X-Content-SHA256"))
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        var id = jdbc.queryForObject("SELECT id FROM vz_device_ref WHERE active ORDER BY id LIMIT 1", UUID.class);
        var body = "{\"deviceIds\":[\"" + id + "\"]}";
        mvc.perform(post("/api/v1/devices/export.xlsx").with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/devices/export.xlsx").with(authentication(token))
                .contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/devices/export.xlsx").with(authentication(token)).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(header().exists("X-Content-SHA256"));
    }
}
