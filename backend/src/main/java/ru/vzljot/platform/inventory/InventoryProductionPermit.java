package ru.vzljot.platform.inventory;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.JdbcTemplate;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.integration.VzljotSqlProperties;
import tools.jackson.databind.ObjectMapper;

/** Pinned, operator-installed permit. No flag, supplied hash or DB row creates approval. */
@Component
@Profile("production")
@ConditionalOnProperty(name="app.inventory.production.enabled",havingValue="true")
class InventoryProductionPermit {
    static final String VERSION="inventory-production-permit-v1";
    private final InventoryProductionProperties properties;
    private final VzljotSqlProperties source;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private final InventoryProductionReview review;
    InventoryProductionPermit(InventoryProductionProperties properties,VzljotSqlProperties source,ObjectMapper json,JdbcTemplate jdbc) {
        this.properties=properties;this.source=source;this.json=json;this.jdbc=jdbc;
        this.review=readPermit();
    }
    InventoryProductionReview review() { verifyFiles();return review; }
    void guard(UUID installation) {
        verifyFiles();
        if(!review.installation().equals(installation) || !Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM vzljot_installation WHERE id=?
                AND database_product='Microsoft SQL Server' AND read_enabled AND NOT write_enabled)
            """,Boolean.class,installation))) throw InventorySnapshot.failure("INVENTORY_SOURCE_BINDING_CONFLICT");
    }
    private void verifyFiles() {
        if(!review.equals(readPermit())) throw InventoryProductionReview.invalid();
    }
    private InventoryProductionReview readPermit() {
        try {
            if(!properties.enabled() || !source.enabled()) throw InventoryProductionReview.invalid();
            var path=Path.of(properties.permitFile());
            if(!path.isAbsolute() || Files.isWritable(path)) throw InventoryProductionReview.invalid();
            var bytes=readFile(path,65536);
            if(!HexFormat.of().formatHex(sha(bytes)).equals(properties.permitSha256())) throw InventoryProductionReview.invalid();
            var strict=json.rebuild().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
            var node=strict.readTree(bytes);
            var names=new HashSet<String>();
            for(var entry:node.properties()) names.add(entry.getKey());
            if(!names.equals(Set.of("version","mapping","scope","dates","rollback","maxRowsPerGroup","installationId",
                    "projectionFingerprint","evidenceSha256","applicationImageSha256","compatibleRollbackImageSha256",
                    "compatibilityEvidenceSha256","sourceIdentitySha256","scopeDateDecisionSha256","legacyRetirementEvidenceSha256",
                    "scopeDateDecision","compatibilityScope","legacyProcessStatus","fixtureOnly"))) throw InventoryProductionReview.invalid();
            if(!node.isObject() || !VERSION.equals(node.path("version").asString())
                    || !InventorySnapshot.MAPPING.equals(node.path("mapping").asString())
                    || !InventoryHandoffReview.SCOPE.equals(node.path("scope").asString())
                    || !InventoryHandoffReview.DATES.equals(node.path("dates").asString())
                    || !InventoryHandoffReview.ROLLBACK.equals(node.path("rollback").asString())
                    || !node.path("maxRowsPerGroup").isInt() || node.path("maxRowsPerGroup").asInt()!=InventorySnapshot.MAX_ROWS
                    || !"APPROVE_SCOPE_AND_DATE_PROJECTION".equals(node.path("scopeDateDecision").asString())
                    || !"FULL".equals(node.path("compatibilityScope").asString())
                    || !"RETIRED".equals(node.path("legacyProcessStatus").asString())
                    || !node.path("fixtureOnly").isBoolean() || node.path("fixtureOnly").asBoolean()) throw InventoryProductionReview.invalid();
            var result=new InventoryProductionReview(UUID.fromString(node.path("installationId").asString()),
                node.path("projectionFingerprint").asString(),node.path("evidenceSha256").asString(),
                node.path("applicationImageSha256").asString(),node.path("compatibleRollbackImageSha256").asString(),
                node.path("compatibilityEvidenceSha256").asString(),node.path("sourceIdentitySha256").asString(),
                node.path("scopeDateDecisionSha256").asString(),node.path("legacyRetirementEvidenceSha256").asString(),properties.permitSha256());
            if(!sourceIdentity(source).equals(result.sourceIdentitySha256())
                    || !(result.applicationImageSha256().equals(properties.runningImageSha256())
                        || result.compatibleRollbackImageSha256().equals(properties.runningImageSha256()))) throw InventoryProductionReview.invalid();
            return result;
        } catch(IOException | RuntimeException failure) { throw InventoryProductionReview.invalid(); }
    }
    static String sourceIdentity(VzljotSqlProperties source) throws IOException {
        var trust=readFile(Path.of(source.trustStore()),1024*1024);
        var fields=List.of(source.host().toLowerCase(Locale.ROOT),Integer.toString(source.port()),source.database(),source.username());
        for(var field:fields) if(field.isBlank() || field.contains("|") || field.chars().anyMatch(c->c<32)) throw InventoryProductionReview.invalid();
        if(source.port()<1 || source.port()>65535) throw InventoryProductionReview.invalid();
        return Sha256.hex(String.join("|",fields)+"|"+HexFormat.of().formatHex(sha(trust)));
    }
    private static byte[] sha(byte[] bytes) {
        try { return MessageDigest.getInstance("SHA-256").digest(bytes); }
        catch(java.security.NoSuchAlgorithmException failure) { throw new IllegalStateException(failure); }
    }
    static byte[] readFile(Path path,int maxBytes) throws IOException {
        for(var part=path.toAbsolutePath();part!=null;part=part.getParent())
            if(Files.isSymbolicLink(part)) throw InventoryProductionReview.invalid();
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw InventoryProductionReview.invalid();
        try(var stream=Files.newInputStream(path)) {
            var bytes=stream.readNBytes(maxBytes+1);
            if(bytes.length>maxBytes) throw InventoryProductionReview.invalid();
            return bytes;
        }
    }
}
