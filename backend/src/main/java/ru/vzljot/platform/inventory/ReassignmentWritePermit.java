package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlProperties;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Pins the dedicated write identity and installed source evidence to a reviewed inventory release. */
final class ReassignmentWritePermit {
    static final String VERSION = "reassignment-write-permit-v1";
    static final String DECISION = "APPROVE_DEVICE_REASSIGNMENT_WRITE";
    private static final Set<String> FIELDS = Set.of("version", "decision", "fixtureOnly", "installationId",
        "inventoryPolicySha256", "writerIdentitySha256", "metadataSha256", "approvedImageSha256",
        "qualificationEvidenceSha256", "recoveryEvidenceSha256");

    private final ReassignmentWriteProperties properties;
    private final InventoryProductionProperties inventoryProperties;
    private final InventoryProductionPermit inventory;
    private final VzljotSqlProperties reader;
    private final ObjectMapper json;

    ReassignmentWritePermit(ReassignmentWriteProperties properties, InventoryProductionProperties inventoryProperties,
            InventoryProductionPermit inventory, VzljotSqlProperties reader, ObjectMapper json) {
        this.properties = properties;
        this.inventoryProperties = inventoryProperties;
        this.inventory = inventory;
        this.reader = reader;
        this.json = json.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    }

    Review authorize(UUID installation) {
        var review = read(installation);
        inventory.guard(installation);
        return review;
    }

    /** Local validation for use while source locks are held. */
    Review read(UUID installation) {
        try {
            if (!properties.enabled() || installation == null || !reader.enabled()
                    || blank(properties.writerUsername()) || properties.writerUsername().equalsIgnoreCase(reader.username())
                    || blank(properties.writerPassword()) || blank(properties.writerTrustStorePassword())
                    || !properties.writerDatabase().equals(reader.database())) throw invalid();
            var path = Path.of(properties.permitFile());
            var bytes = readOnly(path, 65_536);
            var digest = Sha256.hex(bytes);
            if (!digest.equals(properties.permitSha256())) throw invalid();

            var node = json.readTree(bytes);
            var names = new HashSet<String>();
            for (var field : node.properties()) names.add(field.getKey());
            if (!node.isObject() || !names.equals(FIELDS) || !VERSION.equals(node.path("version").asString())
                    || !DECISION.equals(node.path("decision").asString()) || !node.path("fixtureOnly").isBoolean()
                    || node.path("fixtureOnly").asBoolean() || !installation.toString().equals(node.path("installationId").asString())) {
                throw invalid();
            }

            var approvedInventory = inventory.review();
            if (!installation.equals(approvedInventory.installation())
                    || !approvedInventory.policyHash().equals(hash(node, "inventoryPolicySha256"))
                    || !inventoryProperties.runningImageSha256().equals(hash(node, "approvedImageSha256"))
                    || !writerIdentity(properties).equals(hash(node, "writerIdentitySha256"))) throw invalid();
            hash(node, "qualificationEvidenceSha256");
            return new Review(digest, hash(node, "metadataSha256"), hash(node, "recoveryEvidenceSha256"));
        } catch (IOException | RuntimeException failure) {
            throw invalid();
        }
    }

    static String writerIdentity(ReassignmentWriteProperties source) throws IOException {
        var fields = List.of(source.writerHost().toLowerCase(Locale.ROOT), Integer.toString(source.writerPort()),
            source.writerDatabase(), source.writerUsername());
        if (source.writerPort() < 1 || source.writerPort() > 65_535 || fields.stream().anyMatch(field ->
                field.isBlank() || field.length() > 255 || field.contains("|")
                    || !field.equals(field.strip()) || field.chars().anyMatch(Character::isISOControl))) throw invalid();
        var trust = readOnly(Path.of(source.writerTrustStore()), 1024 * 1024);
        return Sha256.hex(String.join("|", fields) + "|" + Sha256.hex(trust));
    }

    private static byte[] readOnly(Path path, int maximum) throws IOException {
        if (!path.isAbsolute() || !path.normalize().equals(path) || Files.isWritable(path)) throw invalid();
        return InventoryProductionPermit.readFile(path, maximum);
    }

    private static String hash(JsonNode node, String name) {
        var field = node.path(name);
        var hash = field.asString();
        if (!field.isString() || !hash.matches("[a-f0-9]{64}")) throw invalid();
        return hash;
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REASSIGNMENT_WRITE_PERMIT_INVALID",
            "Разрешение на запись переназначения недоступно или не соответствует источнику.");
    }

    record Review(String contractSha256, String metadataSha256, String recoveryEvidenceSha256) {}
}
