package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlProperties;
import tools.jackson.databind.json.JsonMapper;

class InventoryProductionPermitTest {
    @TempDir Path temporary;
    Path path,trust;
    VzljotSqlProperties source;
    Map<String,Object> values;
    final UUID installation=UUID.randomUUID();
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    @BeforeEach void setup() throws Exception {
        temporary=temporary.toRealPath();trust=temporary.resolve("trust.p12");trust.toFile().deleteOnExit();
        Files.writeString(trust,"synthetic trust anchor; no credential");
        source=new VzljotSqlProperties(true,"fixture.host",1433,"fixture_database","fixture_reader","synthetic-password",trust.toString(),"fixture-trust-password");
        path=temporary.resolve("permit.json");values=values(installation,InventoryProductionPermit.sourceIdentity(source));
    }
    static Map<String,Object> values(UUID installation,String sourceIdentity) {
        var values=new LinkedHashMap<String,Object>();
        values.put("version",InventoryProductionPermit.VERSION);values.put("installationId",installation.toString());
        values.put("mapping",InventorySnapshot.MAPPING);values.put("scope",InventoryHandoffReview.SCOPE);values.put("dates",InventoryHandoffReview.DATES);
        values.put("rollback",InventoryHandoffReview.ROLLBACK);values.put("maxRowsPerGroup",InventorySnapshot.MAX_ROWS);
        values.put("projectionFingerprint",InventorySnapshotTest.FINGERPRINT);values.put("evidenceSha256","a".repeat(64));
        values.put("applicationImageSha256","b".repeat(64));values.put("compatibleRollbackImageSha256","c".repeat(64));
        values.put("compatibilityEvidenceSha256","d".repeat(64));values.put("sourceIdentitySha256",sourceIdentity);
        values.put("scopeDateDecisionSha256","e".repeat(64));values.put("legacyRetirementEvidenceSha256","f".repeat(64));
        values.put("scopeDateDecision","APPROVE_SCOPE_AND_DATE_PROJECTION");values.put("compatibilityScope","FULL");
        values.put("legacyProcessStatus","RETIRED");values.put("fixtureOnly",false);return values;
    }
    InventoryProductionProperties write(String image) throws Exception {
        Files.deleteIfExists(path);String json=JsonMapper.builder().build().writeValueAsString(values);
        Files.writeString(path,json);Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("r--r--r--"));
        return new InventoryProductionProperties(true,path.toString(),Sha256.hex(json),image);
    }
    InventoryProductionPermit permit(String image) throws Exception {
        return new InventoryProductionPermit(write(image),source,JsonMapper.builder().build(),jdbc);
    }
    void invalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->{
            assertThat(e.code()).isEqualTo("INVENTORY_PRODUCTION_PERMIT_INVALID");
            assertThat(e.getCause()).isNull();assertThat(e.getMessage()).doesNotContain("synthetic-password","fixture_reader");
        });
    }
    @Test void pinnedNativePermitAcceptsCandidateAndExplicitCompatibleRollbackOnly() throws Exception {
        var candidate=permit("b".repeat(64));assertThat(candidate.review().sourceIdentitySha256()).isEqualTo(InventoryProductionPermit.sourceIdentity(source));
        assertThat(candidate.review().policyHash()).matches("[a-f0-9]{64}");
        assertThat(candidate.review().metadata().get("version")).isEqualTo(InventoryProductionReview.VERSION);
        assertThat(permit("c".repeat(64)).review()).isEqualTo(candidate.review());
        var wrong=write("0".repeat(64));invalid(()->new InventoryProductionPermit(wrong,source,JsonMapper.builder().build(),jdbc));
        verifyNoInteractions(jdbc);
    }
    @Test void flagsCannotReplaceScopeReviewFullCompatibilityOrLegacyRetirement() throws Exception {
        var original=new LinkedHashMap<>(values);
        for(var entry:Map.of("scopeDateDecision","DEFER","compatibilityScope","PILOT","legacyProcessStatus","RUNNING",
                "version","inventory-fixture-handoff-v1","sourceIdentitySha256","0".repeat(64)).entrySet()) {
            values=new LinkedHashMap<>(original);values.put(entry.getKey(),entry.getValue());var properties=write("b".repeat(64));
            invalid(()->new InventoryProductionPermit(properties,source,JsonMapper.builder().build(),jdbc));
        }
        values=new LinkedHashMap<>(original);values.put("fixtureOnly",true);var fixture=write("b".repeat(64));
        invalid(()->new InventoryProductionPermit(fixture,source,JsonMapper.builder().build(),jdbc));
        values=new LinkedHashMap<>(original);values.put("capabilityApproved",true);var extra=write("b".repeat(64));
        invalid(()->new InventoryProductionPermit(extra,source,JsonMapper.builder().build(),jdbc));
        verifyNoInteractions(jdbc);
    }
    @Test void changedPermitOrTrustAnchorRefusesUseBeforeReadingOrMutatingDatabase() throws Exception {
        var permit=permit("b".repeat(64));
        Files.delete(path);Files.writeString(path,"changed private permit");Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("r--r--r--"));
        invalid(()->permit.guard(installation));
        var fresh=permit("b".repeat(64));Files.writeString(trust,"changed trust anchor");invalid(fresh::review);
        verifyNoInteractions(jdbc);
    }
    @Test void sourceBindingRejectsWrongInstallationAndDatabaseCapability() throws Exception {
        var permit=permit("b".repeat(64));
        assertThatThrownBy(()->permit.guard(UUID.randomUUID())).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_SOURCE_BINDING_CONFLICT"));
        verifyNoInteractions(jdbc);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(installation))).thenReturn(false);
        assertThatThrownBy(()->permit.guard(installation)).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_SOURCE_BINDING_CONFLICT"));
    }
    @Test void writableSymlinkDuplicateKeyAndOversizePermitsAreRefused() throws Exception {
        var properties=write("b".repeat(64));Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("rw-------"));
        invalid(()->new InventoryProductionPermit(properties,source,JsonMapper.builder().build(),jdbc));
        var real=temporary.resolve("original.json");Files.move(path,real);Files.setPosixFilePermissions(real,PosixFilePermissions.fromString("r--r--r--"));
        Files.createSymbolicLink(path,real);invalid(()->new InventoryProductionPermit(properties,source,JsonMapper.builder().build(),jdbc));
        Files.delete(path);String duplicate=JsonMapper.builder().build().writeValueAsString(values).replace("{","{\"fixtureOnly\":true,");
        Files.writeString(path,duplicate);Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("r--r--r--"));
        var duplicateProperties=new InventoryProductionProperties(true,path.toString(),Sha256.hex(duplicate),"b".repeat(64));
        invalid(()->new InventoryProductionPermit(duplicateProperties,source,JsonMapper.builder().build(),jdbc));
        Files.delete(path);Files.writeString(path," ".repeat(65537));Files.setPosixFilePermissions(path,PosixFilePermissions.fromString("r--r--r--"));
        var large=new InventoryProductionProperties(true,path.toString(),Sha256.hex(" ".repeat(65537)),"b".repeat(64));
        invalid(()->new InventoryProductionPermit(large,source,JsonMapper.builder().build(),jdbc));
    }
    @Test void configurationAndControlInputsNeverRenderCredentialsOrProofs() {
        assertThat(source.toString()).doesNotContain("synthetic-password","fixture-trust-password","fixture_reader");
        assertThat(new InventoryProductionProperties(true,"private-path","private-hash","private-image").toString()).doesNotContain("private");
        assertThat(new InventoryProductionController.Control(0L,"a".repeat(64),"private-proof","private reason").toString()).doesNotContain("private");
    }
}
