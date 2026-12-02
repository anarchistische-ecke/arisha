package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlProperties;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Disposition;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Outcome;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.ReviewEvidence;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class MssqlReassignmentWriteGatewayTest {
    private static final String IMAGE = "a".repeat(64);
    private static final String RECOVERY = "b".repeat(64);
    private static final String METADATA = "c".repeat(64);
    private static final UUID INSTALLATION = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");

    @TempDir Path temp;
    private Path permitPath;
    private Path trustPath;
    private final ObjectMapper json = JsonMapper.builder().build();
    private final InventoryProductionPermit inventory = mock(InventoryProductionPermit.class);
    private final InventoryProductionProperties inventoryProperties =
        new InventoryProductionProperties(true, "fixture", "d".repeat(64), IMAGE);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private final ReassignmentAttemptEvidence recovery = mock(ReassignmentAttemptEvidence.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private VzljotSqlProperties reader;
    private Map<String,Object> approval;

    @BeforeEach void setup() throws Exception {
        var root = temp.toRealPath();
        permitPath = root.resolve("write-permit.json");
        trustPath = root.resolve("fixture-truststore.p12");
        readOnly(trustPath, "Synthetic CA fixture");
        reader = new VzljotSqlProperties(true, "read-fixture.invalid", 1433, "fixture_db", "fixture_reader",
            "test read credential", trustPath.toString(), "test CA credential");
        var reviewed = new InventoryProductionReview(INSTALLATION, "d".repeat(64), "d".repeat(64), IMAGE,
            "e".repeat(64), "d".repeat(64), "d".repeat(64), "d".repeat(64), "d".repeat(64), "d".repeat(64));
        when(inventory.review()).thenReturn(reviewed);
        when(recovery.supports(INSTALLATION, RECOVERY)).thenReturn(true);
        approval = new LinkedHashMap<>(Map.of(
            "version", ReassignmentWritePermit.VERSION, "decision", ReassignmentWritePermit.DECISION,
            "fixtureOnly", false, "installationId", INSTALLATION.toString(),
            "inventoryPolicySha256", reviewed.policyHash(), "writerIdentitySha256", ReassignmentWritePermit.writerIdentity(properties("")),
            "metadataSha256", METADATA, "approvedImageSha256", IMAGE, "qualificationEvidenceSha256", "f".repeat(64),
            "recoveryEvidenceSha256", RECOVERY));
    }

    @Test void gatewayUsesOnlyThePinnedPermitAndTheApprovedRecoveryProvider() throws Exception {
        var properties = writeApproval();
        var gateway = gateway(properties);
        assertThat(gateway.approvedContract(INSTALLATION)).isEmpty();

        beans.registerSingleton("recovery", recovery);
        assertThat(gateway.approvedContract(INSTALLATION)).contains(properties.permitSha256());
        verify(inventory, times(2)).guard(INSTALLATION);
        assertThat(gateway.approvedContract(UUID.randomUUID())).isEmpty();

        var attempt = attempt(properties.permitSha256(), NOW.plusSeconds(10));
        var result = new ReviewEvidence(Disposition.NOT_APPLIED, List.of(), "0".repeat(64));
        when(recovery.inspect(attempt)).thenReturn(Optional.of(result));
        assertThat(gateway.inspect(attempt)).contains(result);
        assertThat(gateway.inspect(attempt(properties.permitSha256(), NOW))).isEmpty();
        assertThat(gateway.applyAndVerify(attempt("0".repeat(64), NOW.plusSeconds(10))).outcome()).isEqualTo(Outcome.STALE);

        when(recovery.supports(INSTALLATION, RECOVERY)).thenReturn(false);
        assertThat(gateway.approvedContract(INSTALLATION)).isEmpty();
        assertThat(gateway.inspect(attempt)).isEmpty();
    }

    @Test void permitRejectsFixtureWrongReleaseWrongInventoryPolicyAndUnapprovedDecision() throws Exception {
        var original = new LinkedHashMap<>(approval);
        for (var mismatch : Map.of("fixtureOnly", true, "approvedImageSha256", "0".repeat(64),
                "inventoryPolicySha256", "0".repeat(64), "decision", "DEFER",
                "writerIdentitySha256", "0".repeat(64)).entrySet()) {
            approval = new LinkedHashMap<>(original);
            approval.put(mismatch.getKey(), mismatch.getValue());
            assertThatThrownBy(() -> permit(writeApproval()).read(INSTALLATION))
                .isInstanceOfSatisfying(ApiException.class, error ->
                    assertThat(error.code()).isEqualTo("REASSIGNMENT_WRITE_PERMIT_INVALID"));
        }
        verifyNoInteractions(recovery);
    }

    @Test void driftInTheInstalledPermitOrTrustAnchorEndsApproval() throws Exception {
        beans.registerSingleton("recovery", recovery);
        var configured = writeApproval();
        var gateway = gateway(configured);
        assertThat(gateway.approvedContract(INSTALLATION)).contains(configured.permitSha256());
        readOnly(permitPath, "changed permit");
        assertThat(gateway.approvedContract(INSTALLATION)).isEmpty();

        var renewed = writeApproval();
        gateway = gateway(renewed);
        assertThat(gateway.approvedContract(INSTALLATION)).contains(renewed.permitSha256());
        readOnly(trustPath, "Different CA fixture");
        assertThat(gateway.approvedContract(INSTALLATION)).isEmpty();
    }

    @Test void productionAndBothRegistrationFlagsAreRequiredForTheGatewayBean() throws Exception {
        var properties = writeApproval();
        assertThat(registered("verification", true, true, properties)).isFalse();
        assertThat(registered("production", false, true, properties)).isFalse();
        assertThat(registered("production", true, false, properties)).isFalse();
        assertThat(registered("production", true, true, properties)).isTrue();
    }

    @Test void writeApprovalRequiresAnIndependentReceiptDatabaseAndEpoch() throws Exception {
        beans.registerSingleton("recovery", recovery);
        var properties = writeApproval();
        var config = receiptConfiguration();
        for (String invalid : List.of("", properties.writerDatabase().toUpperCase(java.util.Locale.ROOT),
                "master", "fixture]; SELECT 1")) {
            var recoveryConfig = new ReassignmentRecoveryProperties(config.installationId(), config.username(),
                config.password(), config.qualificationSha256(), invalid, config.ledgerEpoch(), config.sourceFork(), config.ledgerFork());
            assertThat(gateway(properties, recoveryConfig).approvedContract(INSTALLATION)).isEmpty();
        }
        var noEpoch = new ReassignmentRecoveryProperties(config.installationId(), config.username(),
            config.password(), config.qualificationSha256(), config.ledgerDatabase(), null, config.sourceFork(), config.ledgerFork());
        assertThat(gateway(properties, noEpoch).approvedContract(INSTALLATION)).isEmpty();
        assertThat(gateway(properties, config).approvedContract(INSTALLATION)).contains(properties.permitSha256());
    }

    @Test void missingSourceOrLedgerForkDisablesApprovalEvenWhenProviderSupports() throws Exception {
        beans.registerSingleton("recovery", recovery);
        var properties = writeApproval();
        var config = receiptConfiguration();
        var noSource = new ReassignmentRecoveryProperties(config.installationId(), config.username(),
            config.password(), config.qualificationSha256(), config.ledgerDatabase(), config.ledgerEpoch(),
            null, config.ledgerFork());
        assertThat(gateway(properties, noSource).approvedContract(INSTALLATION)).isEmpty();
        var noLedger = new ReassignmentRecoveryProperties(config.installationId(), config.username(),
            config.password(), config.qualificationSha256(), config.ledgerDatabase(), config.ledgerEpoch(),
            config.sourceFork(), null);
        assertThat(gateway(properties, noLedger).approvedContract(INSTALLATION)).isEmpty();
    }

    @Test void approvalHashChangesWithEachForkIndependentlyAndIsNullWhenEitherMissing() throws Exception {
        var writer = writeApproval();
        var base = receiptConfiguration();

        var hash = MssqlReassignmentRecoveryConfiguration.approvalHash(writer, base, reader);
        assertThat(hash).isNotNull();
        var otherSource = new ReassignmentRecoveryProperties(base.installationId(), base.username(),
            base.password(), base.qualificationSha256(), base.ledgerDatabase(), base.ledgerEpoch(),
            UUID.randomUUID(), base.ledgerFork());
        var otherLedger = new ReassignmentRecoveryProperties(base.installationId(), base.username(),
            base.password(), base.qualificationSha256(), base.ledgerDatabase(), base.ledgerEpoch(),
            base.sourceFork(), UUID.randomUUID());
        assertThat(MssqlReassignmentRecoveryConfiguration.approvalHash(writer, otherSource, reader)).isNotEqualTo(hash);
        assertThat(MssqlReassignmentRecoveryConfiguration.approvalHash(writer, otherLedger, reader)).isNotEqualTo(hash);

        var noSource = new ReassignmentRecoveryProperties(base.installationId(), base.username(),
            base.password(), base.qualificationSha256(), base.ledgerDatabase(), base.ledgerEpoch(),
            null, base.ledgerFork());
        var noLedger = new ReassignmentRecoveryProperties(base.installationId(), base.username(),
            base.password(), base.qualificationSha256(), base.ledgerDatabase(), base.ledgerEpoch(),
            base.sourceFork(), null);
        assertThat(MssqlReassignmentRecoveryConfiguration.approvalHash(writer, noSource, reader)).isNull();
        assertThat(MssqlReassignmentRecoveryConfiguration.approvalHash(writer, noLedger, reader)).isNull();
    }

    private boolean registered(String profile, boolean inventoryEnabled, boolean writerEnabled,
            ReassignmentWriteProperties properties) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profile);
            TestPropertyValues.of("app.inventory.production.enabled=" + inventoryEnabled,
                "app.reassignment.write.enabled=" + writerEnabled).applyTo(context);
            context.registerBean(ReassignmentWriteProperties.class, () -> properties);
            context.registerBean(InventoryProductionProperties.class, () -> inventoryProperties);
            context.registerBean(InventoryProductionPermit.class, () -> inventory);
            context.registerBean(VzljotSqlProperties.class, () -> reader);
            context.registerBean(ObjectMapper.class, () -> json);
            context.registerBean(Clock.class, () -> clock);
            context.registerBean(ReassignmentAttemptJournal.class, () -> mock(ReassignmentAttemptJournal.class));
            context.registerBean(ReassignmentRecoveryProperties.class, MssqlReassignmentWriteGatewayTest::receiptConfiguration);
            context.register(MssqlReassignmentWriteGateway.class);
            context.refresh();
            return !context.getBeansOfType(ReassignmentWriteGateway.class).isEmpty();
        }
    }

    private static Attempt attempt(String contract, Instant deadline) {
        var plan = new CommandPlan(1, INSTALLATION, UUID.randomUUID(), 1, NOW, UUID.randomUUID(),
            1, UUID.randomUUID(), 2, NOW, "Fixture", List.of());
        return new Attempt(UUID.randomUUID(), UUID.randomUUID(), contract, deadline, plan);
    }

    private MssqlReassignmentWriteGateway gateway(ReassignmentWriteProperties properties) {
        return gateway(properties, receiptConfiguration());
    }

    private MssqlReassignmentWriteGateway gateway(ReassignmentWriteProperties properties,
            ReassignmentRecoveryProperties recoveryConfig) {
        return new MssqlReassignmentWriteGateway(properties, inventoryProperties, inventory, reader,
            json, beans.getBeanProvider(ReassignmentAttemptEvidence.class), mock(ReassignmentAttemptJournal.class),
            recoveryConfig, clock);
    }

    private static ReassignmentRecoveryProperties receiptConfiguration() {
        return new ReassignmentRecoveryProperties(INSTALLATION, "fixture-recovery", "synthetic", "b".repeat(64),
            "FixtureReceiptLedger", UUID.fromString("11111111-1111-1111-1111-111111111111"),
            UUID.fromString("22222222-2222-2222-2222-222222222222"), UUID.fromString("33333333-3333-3333-3333-333333333333"));
    }

    private ReassignmentWritePermit permit(ReassignmentWriteProperties properties) {
        return new ReassignmentWritePermit(properties, inventoryProperties, inventory, reader, json);
    }

    private ReassignmentWriteProperties writeApproval() throws Exception {
        var body = json.writeValueAsString(approval);
        readOnly(permitPath, body);
        return properties(Sha256.hex(body));
    }

    private ReassignmentWriteProperties properties(String permitSha) {
        return new ReassignmentWriteProperties(true, permitPath.toString(), permitSha, "write-fixture.invalid",
            1433, "fixture_db", "fixture_writer", "test write credential", trustPath.toString(), "test CA credential");
    }

    private static void readOnly(Path path, String content) throws Exception {
        Files.deleteIfExists(path);
        Files.writeString(path, content);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("r--r--r--"));
    }
}
