package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.vzljot.platform.IsolatedSchemaTest;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","spring.flyway.locations=classpath:db/migration,classpath:db/devmigration"})
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="inventory.read")
@Transactional
class RegistryFilterIntegrationTest extends IsolatedSchemaTest {
    static final String SCHEMA="registry_filter_"+UUID.randomUUID().toString().replace("-","");
    @Autowired InventoryService inventory;
    @Autowired JdbcTemplate jdbc;
    @Autowired WebApplicationContext context;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv().getOrDefault("TEST_POSTGRES_USER","vzljot_app"));
        r.add("spring.datasource.password",()->System.getenv().getOrDefault("TEST_POSTGRES_PASSWORD","vzljot_dev_only"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    @BeforeEach void dates() {
        jdbc.update("UPDATE vz_device_ref SET next_verification_date=CASE external_device_id WHEN 1101 THEN DATE '2026-10-01' WHEN 1102 THEN DATE '2026-10-02' WHEN 1103 THEN DATE '2026-10-03' ELSE NULL END");
    }
    @Test void inclusiveBoundsAndCountAgreeAcrossBothCursorDirections() {
        for(var direction:List.of("asc","desc")) {
            var first=inventory.devices(null,null,null,null,null,1,null,direction,"2026-10-01","2026-10-02",null);
            var second=inventory.devices(null,null,null,null,first.nextCursor(),1,null,direction,"2026-10-01","2026-10-02",null);
            assertThat(first.totalEstimate()).isEqualTo(2);assertThat(second.totalEstimate()).isEqualTo(2);
            assertThat(first.items()).hasSize(1);assertThat(second.items()).hasSize(1);assertThat(second.nextCursor()).isNull();
            assertThat(first.items().getFirst().id()).isNotEqualTo(second.items().getFirst().id());
            assertThat(List.of(first.items().getFirst().nextVerificationDate(),second.items().getFirst().nextVerificationDate()))
                .containsExactlyInAnyOrder(java.time.LocalDate.parse("2026-10-01"),java.time.LocalDate.parse("2026-10-02"));
        }
    }
    @Test void missingKnownAndOpenBoundsPartitionRetainedDatesAndCombineWithTypeAndPlacement() {
        var all=inventory.devices(null,null,null,null,null,100,null,null);
        var missing=inventory.devices(null,null,null,null,null,100,null,null,null,null,"MISSING");
        var dated=inventory.devices(null,null,null,null,null,100,null,null,null,null,"DATED");
        assertThat(all.totalEstimate()).isEqualTo(4);assertThat(missing.totalEstimate()).isEqualTo(1);assertThat(dated.totalEstimate()).isEqualTo(3);
        assertThat(missing.items()).allSatisfy(d->assertThat(d.nextVerificationDate()).isNull());
        assertThat(inventory.devices(null,null,null,null,null,100,null,null,"2026-10-02",null,null).totalEstimate()).isEqualTo(2);
        assertThat(inventory.devices(null,null,null,null,null,100,null,null,null,"2026-10-01",null).totalEstimate()).isEqualTo(1);
        var target=dated.items().getFirst();
        var filtered=inventory.devices(target.serial(),target.type().toLowerCase(Locale.ROOT),null,null,null,100,null,null,"2026-10-01","2026-10-03","DATED");
        assertThat(filtered.items()).extracting(InventoryModels.DeviceSummary::id).containsExactly(target.id());
    }
    private void issue(UUID binding, String state) {
        jdbc.update("""
            INSERT INTO issue(id,uute_binding_id,state,field_values,detected_at,origin,created_at,updated_at)
            VALUES (?,?,?,'{}'::jsonb,now(),'IMPORT',now(),now())
            """,UUID.randomUUID(),binding,state);
    }

    @Test void workFiltersMatchCurrentProfileAndIssuesWithoutDuplicatingRows() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var all=inventory.uutes(null,null,null,null,null,50,null,null).items();
        var target=all.getFirst();
        var actor=UUID.randomUUID();
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,'Fixture','not-a-login-password',false,now(),now(),now())
            """,actor,"fixture-"+actor);
        jdbc.update("""
            INSERT INTO operational_dictionary(dictionary_key,entry_code,label,normalized_label,active)
            VALUES ('communicationState','OFFLINE','Нет связи','нет связи',false)
            """);
        jdbc.update("""
            INSERT INTO uute_operational_profile(uute_binding_id,field_values,updated_by,created_at,updated_at)
            VALUES (?,'{"operationalState":"FAULTY","readiness":"READY","communicationState":"OFFLINE"}',?,now(),now())
            """,target.id(),actor);
        issue(target.id(),"OPEN");
        issue(target.id(),"BLOCKED");
        issue(all.getLast().id(),"CANCELLED");
        mvc.perform(get("/api/v1/uutes").param("operationalState","FAULTY").param("readiness","READY")
                .param("communicationState","OFFLINE").param("issueState","ACTIVE").param("zhes",target.zhes()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(1))
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].id").value(target.id().toString()))
            .andExpect(jsonPath("$.items[0].operationalStateLabel").value("Не исправен"))
            .andExpect(jsonPath("$.items[0].readinessLabel").value("Готов"))
            .andExpect(jsonPath("$.items[0].communicationStateLabel").value("Нет связи"));
        for (var key:List.of("operationalState","readiness","communicationState")) {
            mvc.perform(get("/api/v1/uutes").param(key,"__UNSET__").param("limit","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(2))
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.nextCursor").isNotEmpty());
            mvc.perform(get("/api/v1/uutes").param(key,"__UNSET__").param("issueState","ACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(0));
        }
        mvc.perform(get("/api/v1/uutes").param("issueState","NO_ACTIVE"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(2))
            .andExpect(jsonPath("$.items[*].id",org.hamcrest.Matchers.containsInAnyOrder(
                all.get(1).id().toString(),all.getLast().id().toString())));
        mvc.perform(get("/api/v1/uutes").param("issueState","BLOCKED"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(1))
            .andExpect(jsonPath("$.items[0].id").value(target.id().toString()));
        for (var sort:List.of("operationalState","readiness","communicationState","openIssues")) {
            assertThat(inventory.uutes(null,null,null,null,null,1,sort,"desc").items().getFirst().id()).isEqualTo(target.id());
        }
    }

    @Test void validatesWorkFiltersAndPreservesSavedViews() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (var key:List.of("operationalState","readiness","communicationState","issueState")) {
            for (var value:List.of("not a code","A".repeat(65),"%")) {
                mvc.perform(get("/api/v1/uutes").param(key,value)).andExpect(status().isUnprocessableEntity());
                assertThatThrownBy(()->SavedViewService.settings("UUTES",Map.of(key,value)))
                    .isInstanceOf(ru.vzljot.platform.common.ApiException.class);
            }
        }
        mvc.perform(get("/api/v1/uutes").param("issueState","INVALID")).andExpect(status().isUnprocessableEntity());
        mvc.perform(get("/api/v1/uutes").param("sort","unknownField")).andExpect(status().isUnprocessableEntity());
        Map<String,Object> saved=Map.of("operationalState","FAULTY","readiness","READY","communicationState","__UNSET__",
            "issueState","ACTIVE","uuteSort","openIssues","collapsedGroups",List.of("operations"),
            "columnOrder",List.of("communicationState","operationalState","readiness"));
        assertThat(SavedViewService.settings("UUTES",saved)).isEqualTo(saved);
        assertThatThrownBy(()->SavedViewService.settings("DEVICES",Map.of("readiness","READY")))
            .isInstanceOf(ru.vzljot.platform.common.ApiException.class);
        assertThatThrownBy(()->SavedViewService.settings("UUTES",Map.of("uuteSort","unexpected")))
            .isInstanceOf(ru.vzljot.platform.common.ApiException.class);
    }

    @Test void workSortsSupportKeysetPagingInBothDirectionsEvenWhenAllValuesAreMissing() {
        for (var sort:List.of("zhes","rso","operationalState","readiness","communicationState","openIssues")) {
            var ascending=inventory.uutes(null,null,null,null,null,50,sort,"asc").items().stream()
                .map(InventoryModels.UuteSummary::id).toList();
            assertThat(ascending).hasSize(3).doesNotHaveDuplicates();
            for (var direction:List.of("asc","desc")) {
                var ids=new ArrayList<UUID>();
                String cursor=null;
                for (int i=0;i<3;i++) {
                    var page=inventory.uutes(null,null,null,null,cursor,1,sort,direction);
                    assertThat(page.totalEstimate()).isEqualTo(3L);
                    ids.add(page.items().getFirst().id());
                    cursor=page.nextCursor();
                }
                assertThat(cursor).isNull();
                assertThat(ids).isEqualTo(direction.equals("asc") ? ascending : ascending.reversed());
            }
        }
        var first=inventory.uutes(null,null,null,null,null,1,"readiness","asc");
        assertThatThrownBy(()->inventory.uutes(null,null,null,null,first.nextCursor(),1,"openIssues","asc"))
            .isInstanceOf(ru.vzljot.platform.common.ApiException.class);
    }

    @Test void referenceFiltersUseExactCaseInsensitiveValuesAndIntersection() {
        var all=inventory.uutes(null,null,null,null,null,50,null,null);
        var target=all.items().getFirst();
        assertThat(inventory.uutes(null,target.zhes().toLowerCase(Locale.ROOT),target.rso().toLowerCase(Locale.ROOT),null,null,50,null,null).items())
            .extracting(InventoryModels.UuteSummary::id).containsExactly(target.id());
        assertThat(inventory.uutes(null,target.zhes(),"%",null,null,50,null,null).totalEstimate()).isZero();
    }
    @Test void httpRejectsInvalidDatesRangesStatesAndMissingWithBoundsForListAndExport() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for(var path:List.of("/api/v1/devices","/api/v1/devices/export.xlsx")) {
            for(var date:List.of("2026-02-30","0000-01-01","+10000-01-01","2026-1-1","not-a-date"))
                mvc.perform(get(path).param("verificationFrom",date)).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_VERIFICATION_FILTER"));
            mvc.perform(get(path).param("verificationFrom","2026-10-03").param("verificationTo","2026-10-02")).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(path).param("verificationState","MISSING").param("verificationTo","2026-10-02")).andExpect(status().isUnprocessableEntity());
            mvc.perform(get(path).param("verificationState","EXPIRED")).andExpect(status().isUnprocessableEntity());
        }
        mvc.perform(get("/api/v1/devices").param("verificationFrom","2026-10-01").param("verificationTo","2026-10-02")).andExpect(status().isOk()).andExpect(jsonPath("$.totalEstimate").value(2));
    }
    @Test void listProjectsRetainedReferenceValuesAndReviewEvidenceWithoutInferringDevices() {
        var id=inventory.uutes(null,null,null,null,null,50,null,null).items().getFirst().id();
        jdbc.update("UPDATE uute_reference_profile SET contract_number='00042', raw_calculator_number='000123 / неоднозначно', raw_sheet_address='Исходный адрес', calculator_type_text='Непроверенный тип' WHERE uute_binding_id=?",id);
        var list=inventory.uutes(null,null,null,null,null,50,null,null).items().stream().filter(row->row.id().equals(id)).findFirst().orElseThrow();
        var detail=inventory.uute(id);
        assertThat(list.reference()).isEqualTo(detail.reference());
        assertThat(list.mappingSource()).isEqualTo(detail.mappingSource());
        assertThat(list.reviewedAt()).isEqualTo(detail.reviewedAt());
        assertThat(list.reference().contractNumber()).isEqualTo("00042");
        assertThat(list.reference().rawCalculatorNumber()).isEqualTo("000123 / неоднозначно");
        assertThat(list.address()).isEqualTo(detail.node().addressPath()).isNotEqualTo(list.reference().rawSheetAddress());
        jdbc.update("UPDATE vz_node_ref SET address_id=NULL WHERE id=(SELECT node_id FROM uute_binding WHERE id=?)",id);
        var noAddress=inventory.uutes(null,null,null,null,null,50,null,null).items().stream().filter(row->row.id().equals(id)).findFirst().orElseThrow();
        assertThat(noAddress.address()).isNull();
        assertThat(noAddress.reference().rawSheetAddress()).isEqualTo("Исходный адрес");
        jdbc.update("DELETE FROM uute_reference_profile WHERE uute_binding_id=?",id);
        var missing=inventory.uutes(null,null,null,null,null,50,null,null).items().stream().filter(row->row.id().equals(id)).findFirst().orElseThrow();
        assertThat(missing.reference().rawCalculatorNumber()).isNull();
        assertThat(missing.reference().contractNumber()).isNull();
        assertThat(missing.id()).isEqualTo(id);
    }
}
