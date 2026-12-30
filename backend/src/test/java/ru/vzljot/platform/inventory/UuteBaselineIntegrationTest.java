package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static ru.vzljot.platform.inventory.UuteBaselineModels.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ru.vzljot.platform.ControlledClockSchemaTest;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties={"app.exports.worker-enabled=false","app.bootstrap-admin.enabled=false","app.operations.sampling-enabled=false"})
@ActiveProfiles("verification")
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@WithMockUser(authorities="inventory.import")
class UuteBaselineIntegrationTest extends ControlledClockSchemaTest {
    static final String SCHEMA="baseline_"+UUID.randomUUID().toString().replace("-","");
    static final String SHA="b".repeat(64), PROOF="baseline-import-proof", KEY="baseline-fixture-request-01";
    @Autowired JdbcTemplate jdbc;
    @Autowired UuteBaselineService imports;
    @Autowired InventoryRefreshService refresh;
    @Autowired InventoryService inventory;
    @Autowired ObjectMapper json;
    @Autowired WebApplicationContext context;
    @MockitoBean Clock clock;
    UUID installation,user,session;
    Instant now;
    AuthenticatedUser actor;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url",()->System.getenv("TEST_POSTGRES_URL")+"?currentSchema="+SCHEMA);
        r.add("spring.datasource.username",()->System.getenv("TEST_POSTGRES_USER"));
        r.add("spring.datasource.password",()->System.getenv("TEST_POSTGRES_PASSWORD"));
        r.add("spring.flyway.schemas",()->SCHEMA);r.add("spring.flyway.default-schema",()->SCHEMA);
    }
    @BeforeEach void setup() {
        now=Instant.parse("2026-11-04T03:00:00.123456Z");when(clock.instant()).thenAnswer(i->now);
        jdbc.execute("TRUNCATE app_user,vzljot_installation,change_event,outbox_event CASCADE");
        installation=UUID.randomUUID();user=UUID.randomUUID();session=UUID.randomUUID();
        jdbc.update("INSERT INTO app_user(id,username,display_name,password_hash,force_password_change,password_changed_at,created_at,updated_at) VALUES (?,'fixture-admin','Fixture administrator','not-a-login-password',false,?,?,?)",user,ts(),ts(),ts());
        jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at) VALUES (?,'ADMINISTRATOR',?)",user,ts());
        jdbc.update("INSERT INTO application_session(id,token_hash,user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,?,?,?,?,?,?)",session,SHA,user,ts(),ts(),Timestamp.from(now.plusSeconds(300)),Timestamp.from(now.plusSeconds(3600)));
        jdbc.update("INSERT INTO vzljot_installation(id,installation_code,database_product,created_at,updated_at) VALUES (?,?,'SYNTHETIC_FIXTURE',?,?)",installation,"FIXTURE-"+installation,ts(),ts());
        actor=new AuthenticatedUser(user,session,"fixture-admin","Fixture administrator",Set.of(RoleCode.ADMINISTRATOR),Set.of("inventory.import"),false);
        publish();proof(PROOF,"inventory.import",session);
    }
    @AfterAll void cleanup() { stopSchedulers(); jdbc.execute("DROP SCHEMA "+SCHEMA+" CASCADE"); }
    Timestamp ts() {return Timestamp.from(now);}
    void proof(String value,String action,UUID sessionId) {
        jdbc.update("INSERT INTO reauthentication_proof(id,proof_hash,session_id,action,created_at,expires_at) VALUES (?,?,?,?,?,?)",UUID.randomUUID(),Sha256.hex(value),sessionId,action,ts(),Timestamp.from(now.plusSeconds(300)));
    }
    void publish() {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated("fixture",null,List.of(new SimpleGrantedAuthority("integrations.manage"))));
        try {
            refresh.refreshFixture(installation,()->new InventorySnapshot(now,now,SHA,
                List.of(new InventorySnapshot.Address(1,"Fixture city",null),new InventorySnapshot.Address(2,"Fixture street",1)),
                List.of(new InventorySnapshot.Node(1,"Fixture node 1",2,false),new InventorySnapshot.Node(2,"Fixture node 2",2,false)),
                List.of(new InventorySnapshot.Device(1,"Fixture device 1","0001",1,"Fixture type",null,null,null,null),
                        new InventorySnapshot.Device(2,"Fixture device 2","0002",1,"Fixture type",null,null,null,null)),
                List.of(new InventorySnapshot.Attachment(1,1,1),new InventorySnapshot.Attachment(2,2,2)),
                List.of(new InventorySnapshot.Scheme(1,"Fixture scheme 1",1,1,1,null,null,false),new InventorySnapshot.Scheme(2,"Fixture scheme 2",2,1,2,null,null,false))));
        } finally {SecurityContextHolder.getContext().setAuthentication(auth);}
    }
    Entry entry(int number) {
        var cells=new TreeMap<String,Cell>();
        for(int i=1;i<=44;i++)cells.put(i<=26?""+(char)('A'+i-1):"A"+(char)('A'+i-27),new Cell("blank",null,null));
        cells.put("A",cell("n",number));cells.put("B",cell("s","000045"));cells.put("D",cell("s","Fixture office"));
        cells.put("E",cell("s","Fixture supplier"));cells.put("F",cell("s","Original workbook address"));
        cells.put("L",cell("s",String.format("%04d",number)));cells.put("R",cell("s","01"));cells.put("S",cell("s","Fixture type"));
        cells.put("T",new Cell("f",json.valueToTree("=UNTRUSTED_FORMULA()"),json.valueToTree("Historical cached value")));
        return new Entry(number+1,SHA,new Binding("NODE_AND_SCHEME",number,number,number,number),
            new Decision("Original external reviewer",now.minusSeconds(86400),"Previously approved exact match",SHA),cells,
            new ReviewedIdentity("Fixture node "+number,List.of(new AddressIdentity(2,"Fixture street",1),new AddressIdentity(1,"Fixture city",null)),
                new DeviceIdentity("Fixture device "+number,String.format("%04d",number),1,"Fixture type"),new SchemeIdentity("Fixture scheme "+number,1,null)));
    }
    Cell cell(String type,Object value) {return new Cell(type,json.valueToTree(value),null);}
    Plan plan() {
        var pointer=jdbc.queryForMap("SELECT * FROM inventory_snapshot_state WHERE installation_id=?",installation);
        return new Plan(installation,new Evidence(MAPPING,SHEET,SHA,SHA,SHA,SHA,SHA,SHA),
            new Inventory(((Number)pointer.get("generation")).longValue(),((Number)pointer.get("owner_epoch")).longValue(),(String)pointer.get("content_hash"),SHA),List.of(entry(1),entry(2)));
    }
    Receipt apply(Plan plan) {var preview=imports.preview(actor,plan);return imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF));}
    int count(String table) {return jdbc.queryForObject("SELECT count(*) FROM "+table,Integer.class);}
    void code(Runnable work,String code) {assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo(code));}

    @Test void emptyRegistryDistinguishesInitialImportFromFiltersAfterImport() {
        assertThat(inventory.uutes(null,null,null,null,null,50,null,null).warnings())
            .extracting(ru.vzljot.platform.common.ApiPage.Warning::code).contains("UUTE_INITIAL_IMPORT_PENDING");
        apply(plan());
        var filtered=inventory.uutes("NO SUCH ADDRESS",null,null,null,null,50,null,null);
        assertThat(filtered.items()).isEmpty();
        assertThat(filtered.warnings()).extracting(ru.vzljot.platform.common.ApiPage.Warning::code).doesNotContain("UUTE_INITIAL_IMPORT_PENDING");
    }

    @Test @WithAnonymousUser void httpContractRequiresAdminCsrfAndFreshProofAndReturnsPersistedReceipt() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var path="/api/v1/administration/uute-imports";
        var plan=plan();var body=json.writeValueAsString(plan);
        var token=UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("inventory.import")));
        var viewer=UsernamePasswordAuthenticationToken.authenticated(actor,null,List.of(new SimpleGrantedAuthority("inventory.read")));
        mvc.perform(post(path+"/preview").with(csrf()).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(path+"/preview").with(authentication(viewer)).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post(path+"/preview").with(authentication(token)).contentType("application/json").content(body)).andExpect(status().isForbidden());
        var result=mvc.perform(post(path+"/preview").with(authentication(token)).with(csrf()).contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.canApply").value(true)).andExpect(jsonPath("$.readyRows").value(2)).andReturn();
        var preview=json.readValue(result.getResponse().getContentAsString(),Preview.class);
        var request=new Apply(plan,preview.previewSha256(),null);
        mvc.perform(post(path).with(authentication(token)).with(csrf()).header("Idempotency-Key",KEY).contentType("application/json").content(json.writeValueAsString(request)))
            .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("REAUTHENTICATION_REQUIRED"));
        assertThat(count("uute_binding")).isZero();
        var applied=mvc.perform(post(path).with(authentication(token)).with(csrf()).header("Idempotency-Key",KEY).contentType("application/json")
            .content(json.writeValueAsString(new Apply(plan,preview.previewSha256(),PROOF))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.importedRows").value(2)).andReturn();
        var receipt=json.readValue(applied.getResponse().getContentAsString(),Receipt.class);
        assertThat(receipt.planSha256()).isEqualTo(preview.planSha256());
        assertThat(count("uute_baseline_import_row")).isEqualTo(2);
    }

    @Test void previewIsReadOnlyAndImportPreservesRawValuesStableIdsAndExternalReviewer() {
        var plan=plan();int events=count("change_event");int outbox=count("outbox_event");
        var preview=imports.preview(actor,plan);
        assertThat(preview.canApply()).isTrue();assertThat(preview.readyRows()).isEqualTo(2);
        assertThat(count("uute_binding")).isZero();assertThat(count("change_event")).isEqualTo(events);
        var receipt=apply(plan);
        assertThat(receipt.importedRows()).isEqualTo(2);assertThat(count("uute_baseline_import")).isEqualTo(1);
        assertThat(count("uute_reference_profile")).isEqualTo(2);assertThat(count("change_event")).isEqualTo(events+2);
        assertThat(count("outbox_event")).isEqualTo(outbox+2);
        var id=UuteBaselineService.bindingId(installation,plan.entries().getFirst().binding());
        var profile=jdbc.queryForMap("SELECT * FROM uute_reference_profile WHERE uute_binding_id=?",id);
        assertThat(profile.get("contract_number")).isEqualTo("000045");assertThat(profile.get("raw_calculator_number")).isEqualTo("0001");
        assertThat(profile.get("raw_sheet_address")).isEqualTo("Original workbook address");
        assertThat(jdbc.queryForObject("SELECT raw_import->'cells'->'T'->>'raw' FROM uute_reference_profile WHERE uute_binding_id=?",String.class,id)).isEqualTo("=UNTRUSTED_FORMULA()");
        assertThat(jdbc.queryForObject("SELECT original_decision->>'reviewer' FROM uute_baseline_import_row WHERE uute_binding_id=?",String.class,id)).isEqualTo("Original external reviewer");
        assertThat(jdbc.queryForObject("SELECT reviewed_by IS NULL FROM uute_binding WHERE id=?",Boolean.class,id)).isTrue();
        assertThat(jdbc.queryForObject("SELECT generation FROM inventory_snapshot_state WHERE installation_id=?",Long.class,installation)).isEqualTo(plan.inventory().generation());
        assertThat(count("vz_device_ref")).isEqualTo(2);
    }
    @Test void retriesReturnTheSameReceiptWithoutReusingTheProofOrDuplicatingHistory() {
        now=now.plusNanos(789); // Receipt equality must survive PostgreSQL microsecond precision.
        var plan=plan();var preview=imports.preview(actor,plan);var first=apply(plan);int events=count("change_event");
        assertThat(imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF))).isEqualTo(first);
        assertThat(count("change_event")).isEqualTo(events);assertThat(count("uute_binding")).isEqualTo(2);
        var altered=new Plan(plan.installationId(),plan.evidence(),plan.inventory(),List.of(entry(1)));
        code(()->imports.apply(actor,KEY,new Apply(altered,preview.previewSha256(),PROOF)),"UUTE_IMPORT_KEY_REUSED");
        assertThat(imports.preview(actor,plan).blockers()).contains("BASELINE_ALREADY_IMPORTED");
    }
    @Test void currentGoogleLayoutAddsBindingsAndKeepsBothLayoutsSourceCoordinates() {
        var original=plan();
        apply(new Plan(installation,original.evidence(),original.inventory(),List.of(entry(1))));
        var currentEvidence=new Evidence(GOOGLE_2026_11_MAPPING,SHEET,SHA,SHA,SHA,SHA,SHA,SHA);
        var second=entry(2);
        var incomplete=new Plan(installation,currentEvidence,original.inventory(),List.of(second));
        code(()->imports.preview(actor,incomplete),"UUTE_IMPORT_INVALID");
        var cells=new TreeMap<>(second.cells());
        cells.put("X",cell("s","Extra sheet column"));
        cells.put("AS",cell("s","Tail moved one column"));
        var reviewed=new Entry(second.sourceRow(),SHA,second.binding(),second.approval(),cells,second.reviewedIdentity());
        var current=new Plan(installation,currentEvidence,original.inventory(),List.of(reviewed));
        var preview=imports.preview(actor,current);
        assertThat(preview.canApply()).isTrue();
        var proof="current-sheet-import-proof";
        proof(proof,"inventory.import",session);
        var receipt=imports.apply(actor,"current-sheet-fixture-01",new Apply(current,preview.previewSha256(),proof));
        assertThat(receipt.importedRows()).isEqualTo(1);
        assertThat(count("uute_binding")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT source_evidence->>'mappingVersion' FROM uute_baseline_import",String.class))
            .containsExactlyInAnyOrder(MAPPING,GOOGLE_2026_11_MAPPING);
        assertThat(jdbc.queryForObject("SELECT source_cells->'AS'->>'raw' FROM uute_baseline_import_row WHERE import_id=?",
            String.class,receipt.id())).isEqualTo("Tail moved one column");
        assertThat(jdbc.queryForObject("SELECT source_cells->'X'->>'raw' FROM uute_baseline_import_row WHERE import_id=?",
            String.class,receipt.id())).isEqualTo("Extra sheet column");
        assertThat(jdbc.queryForObject("SELECT raw_import->>'mappingVersion' FROM uute_reference_profile WHERE raw_calculator_number='0002'",
            String.class)).isEqualTo(GOOGLE_2026_11_MAPPING);
    }
    @Test void changedPublicationAndChangedRelationshipsRefuseTheWholeBatch() {
        var plan=plan();var preview=imports.preview(actor,plan);
        jdbc.update("UPDATE vz_measure_scheme_ref SET external_node_equip_id=2 WHERE external_measure_scheme_id=1");
        assertThat(imports.preview(actor,plan).rows().getFirst().reasons()).contains("REVIEWED_SCHEME_RELATION_CHANGED");
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"UUTE_IMPORT_BLOCKED");
        assertThat(count("uute_binding")).isZero();assertThat(count("uute_baseline_import")).isZero();
        jdbc.update("UPDATE vz_measure_scheme_ref SET external_node_equip_id=1 WHERE external_measure_scheme_id=1");
        now=now.plusSeconds(10);publish();
        assertThat(imports.preview(actor,plan).blockers()).contains("INVENTORY_SNAPSHOT_CHANGED");
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"UUTE_IMPORT_BLOCKED");
    }
    @Test void pilotOwnershipCannotBecomeFullAsAnImportSideEffect() {
        var plan=plan();jdbc.update("UPDATE inventory_publication_owner SET owner='PILOT' WHERE installation_id=?",installation);
        var preview=imports.preview(actor,plan);assertThat(preview.canApply()).isFalse();assertThat(preview.blockers()).contains("FULL_INVENTORY_REQUIRED");
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"UUTE_IMPORT_FULL_INVENTORY_REQUIRED");
        jdbc.update("DELETE FROM inventory_publication_owner WHERE installation_id=?",installation);
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"UUTE_IMPORT_FULL_INVENTORY_REQUIRED");
        assertThat(count("inventory_publication_owner")).isZero();assertThat(count("uute_binding")).isZero();
    }
    @Test void proofMustBeFreshSessionBoundAndSpecificToImport() {
        var plan=plan();var preview=imports.preview(actor,plan);proof("wrong-action","users.manage",session);
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),"wrong-action")),"REAUTHENTICATION_REQUIRED");
        jdbc.update("UPDATE reauthentication_proof SET expires_at=? WHERE proof_hash=?",Timestamp.from(now.minusSeconds(1)),Sha256.hex(PROOF));
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"REAUTHENTICATION_REQUIRED");
        assertThat(count("uute_binding")).isZero();
    }
    @Test void stalePreviewAndSerialChangesCannotWriteAnything() {
        var plan=plan();code(()->imports.apply(actor,KEY,new Apply(plan,"0".repeat(64),PROOF)),"UUTE_IMPORT_PREVIEW_CHANGED");
        jdbc.update("UPDATE vz_device_ref SET serial='OTHER' WHERE external_device_id=1");
        assertThat(imports.preview(actor,plan).rows().getFirst().reasons()).contains("REVIEWED_DEVICE_SERIAL_CHANGED");
        code(()->apply(plan),"UUTE_IMPORT_BLOCKED");assertThat(count("uute_binding")).isZero();
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={
        "UPDATE vz_node_ref SET name='Changed node' WHERE external_node_id=1",
        "UPDATE vz_device_ref SET name='Changed device' WHERE external_device_id=1",
        "UPDATE vz_device_ref SET external_type_id=99 WHERE external_device_id=1",
        "UPDATE vz_device_ref SET type_name='Changed type' WHERE external_device_id=1",
        "UPDATE vz_address_ref SET name='Changed ancestor' WHERE external_address_id=1",
        "UPDATE vz_address_ref SET parent_id=NULL,parent_external_address_id=NULL WHERE external_address_id=2",
        "UPDATE vz_measure_scheme_ref SET name='Changed scheme' WHERE external_measure_scheme_id=1",
        "UPDATE vz_measure_scheme_ref SET external_scheme_definition_id=99 WHERE external_measure_scheme_id=1",
        "UPDATE vz_measure_scheme_ref SET active_from='2026-01-01',source_payload=jsonb_set(source_payload,'{start}','\"2026-01-01T00:00:00.1234567\"') WHERE external_measure_scheme_id=1"
    })
    void currentPointerCannotAuthorizeChangedReviewedContext(String mutation) {
        jdbc.execute(mutation);
        jdbc.update("UPDATE inventory_snapshot_state SET generation=generation+1,content_hash=?", "d".repeat(64));
        // Even an operator supplying the fresh pointer must retain the reviewed identity.
        var current=plan();var preview=imports.preview(actor,current);
        assertThat(preview.blockers()).doesNotContain("INVENTORY_SNAPSHOT_CHANGED");
        assertThat(preview.rows().getFirst().reasons()).contains("REVIEWED_SOURCE_IDENTITY_CHANGED");
        code(()->apply(current),"UUTE_IMPORT_BLOCKED");
        assertThat(count("uute_binding")).isZero();assertThat(count("uute_baseline_import")).isZero();
    }
    @Test void sourceLocalSchemeStartKeepsFractionalPrecisionWithoutTimezoneInference() {
        var start=java.time.LocalDateTime.parse("2026-01-01T23:59:59.1234567");
        jdbc.update("UPDATE vz_measure_scheme_ref SET active_from='2026-01-01',source_payload=jsonb_set(source_payload,'{start}',to_jsonb(?::text)) WHERE external_measure_scheme_id=1",start.toString());
        var base=plan();var first=entry(1);var identity=first.reviewedIdentity();
        var reviewed=new ReviewedIdentity(identity.nodeName(),identity.addresses(),identity.device(),new SchemeIdentity(identity.scheme().name(),1,start));
        var changed=new Entry(first.sourceRow(),SHA,first.binding(),first.approval(),first.cells(),reviewed);
        assertThat(imports.preview(actor,new Plan(installation,base.evidence(),base.inventory(),List.of(changed))).canApply()).isTrue();
        jdbc.update("UPDATE vz_measure_scheme_ref SET active_from='2026-01-02' WHERE external_measure_scheme_id=1");
        assertThat(imports.preview(actor,new Plan(installation,base.evidence(),base.inventory(),List.of(changed))).canApply()).isFalse();
    }
    @Test void anOutboxFailureRollsBackEveryBindingReceiptAuditAndConsumedProof() {
        var plan=plan();int events=count("change_event");
        jdbc.execute("CREATE FUNCTION refuse_import_outbox() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.event_type='UUTE_BASELINE_IMPORTED' THEN RAISE EXCEPTION 'fixture failure'; END IF; RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER refuse_import_outbox BEFORE INSERT ON outbox_event FOR EACH ROW EXECUTE FUNCTION refuse_import_outbox()");
        try {
            assertThatThrownBy(()->apply(plan)).isInstanceOf(org.springframework.dao.DataAccessException.class);
            assertThat(count("uute_binding")).isZero();assertThat(count("uute_baseline_import")).isZero();assertThat(count("change_event")).isEqualTo(events);
            assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM reauthentication_proof WHERE proof_hash=?",Boolean.class,Sha256.hex(PROOF))).isTrue();
        } finally {jdbc.execute("DROP TRIGGER refuse_import_outbox ON outbox_event");jdbc.execute("DROP FUNCTION refuse_import_outbox()");}
        assertThat(apply(plan).importedRows()).isEqualTo(2);
    }
    @Test void duplicateRowsTargetsAndHelperColumnsAreRejectedBeforePreview() {
        var original=plan();var first=entry(1);
        var duplicate=new Plan(installation,original.evidence(),original.inventory(),List.of(first,first));
        code(()->imports.preview(actor,duplicate),"UUTE_IMPORT_INVALID");
        var sameTarget=new Entry(900,SHA,first.binding(),first.approval(),first.cells(),first.reviewedIdentity());
        code(()->imports.preview(actor,new Plan(installation,original.evidence(),original.inventory(),List.of(first,sameTarget))),"UUTE_IMPORT_INVALID");
        var cells=new TreeMap<>(first.cells());cells.put("AS",cell("s","helper must not import"));
        var helper=new Entry(first.sourceRow(),SHA,first.binding(),first.approval(),cells,first.reviewedIdentity());
        code(()->imports.preview(actor,new Plan(installation,original.evidence(),original.inventory(),List.of(helper))),"UUTE_IMPORT_INVALID");
    }
    @Test void revokedOrDemotedActorsCannotApplyOrReadAReplayReceipt() {
        var plan=plan();var preview=imports.preview(actor,plan);apply(plan);
        jdbc.update("UPDATE application_session SET revoked_at=? WHERE id=?",ts(),session);
        code(()->imports.apply(actor,KEY,new Apply(plan,preview.previewSha256(),PROOF)),"ACCESS_DENIED");
        jdbc.update("UPDATE application_session SET revoked_at=NULL WHERE id=?",session);
        jdbc.update("DELETE FROM user_role WHERE user_id=?",user);
        code(()->imports.preview(actor,plan),"ACCESS_DENIED");
    }
    @Test @WithMockUser(authorities="inventory.read") void viewersCannotPreviewOrApply() {
        var plan=plan();assertThatThrownBy(()->imports.preview(actor,plan)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(()->imports.apply(actor,KEY,new Apply(plan,SHA,PROOF))).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void bindingIdentityDoesNotDependOnWorkbookRowOrLegacyOrdinal() {
        var first=entry(1);var moved=new Entry(999,SHA,first.binding(),first.approval(),first.cells(),first.reviewedIdentity());
        assertThat(UuteBaselineService.bindingId(installation,first.binding())).isEqualTo(UuteBaselineService.bindingId(installation,moved.binding()));
    }
    @Test void earlierRecoveryAuditKeepsItsOriginalSessionCountFieldReadable() {
        var legacy="{\"id\":\""+user+"\",\"username\":\"fixture-admin\",\"displayName\":\"Fixture administrator\",\"enabled\":true,\"forcePasswordChange\":false,\"roles\":[\"ADMINISTRATOR\"],\"version\":1,\"activeSessions\":7}";
        var account=json.readValue(legacy,ru.vzljot.platform.identity.UserAdministrationService.Account.class);
        assertThat(account.activeSessionCount()).isEqualTo(7);
    }
    @Test void retainedImportEvidenceCannotBeRewritten() {
        apply(plan());assertThatThrownBy(()->jdbc.update("UPDATE uute_baseline_import SET row_count=1")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(()->jdbc.update("DELETE FROM uute_baseline_import_row")).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
}
