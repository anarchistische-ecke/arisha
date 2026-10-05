package ru.vzljot.platform.inventory;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import ru.vzljot.platform.common.Sha256;

/** Fixture evidence descriptor, not a production approval or proof of image compatibility. */
public record InventoryHandoffReview(UUID installation,String projectionFingerprint,String evidenceSha256,
        String applicationImageSha256,String compatibleRollbackImageSha256,String compatibilityEvidenceSha256) {
    public static final String VERSION="inventory-fixture-handoff-v1";
    public static final String SCOPE="COMPLETE_TOPOLOGY_INCLUDING_HIDDEN_EXCLUDED_AND_MULTIPLE_ATTACHMENTS";
    public static final String DATES="PRESERVE_LOCAL_TIMESTAMP_AND_PROJECT_LOCAL_DATE_WITHOUT_ZONE_CONVERSION";
    public static final String ROLLBACK="PAUSE_REFRESH_RETAIN_FULL_OWNER_REQUIRE_COMPATIBLE_IMAGE";
    public InventoryHandoffReview {
        if(installation==null) throw InventorySnapshot.failure("INVENTORY_HANDOFF_REVIEW_REQUIRED");
        for(String hash:new String[]{projectionFingerprint,evidenceSha256,applicationImageSha256,
                compatibleRollbackImageSha256,compatibilityEvidenceSha256})
            if(hash==null || !hash.matches("[a-f0-9]{64}"))
                throw InventorySnapshot.failure("INVENTORY_HANDOFF_REVIEW_REQUIRED");
    }
    public String policyHash() {
        return Sha256.hex(String.join("|",List.of(VERSION,installation.toString(),InventorySnapshot.MAPPING,
            SCOPE,DATES,ROLLBACK,Integer.toString(InventorySnapshot.MAX_ROWS),projectionFingerprint,evidenceSha256,
            applicationImageSha256,compatibleRollbackImageSha256,compatibilityEvidenceSha256)));
    }
    Map<String,Object> metadata() {
        return Map.of("version",VERSION,"mapping",InventorySnapshot.MAPPING,"scope",SCOPE,"dates",DATES,
            "rollback",ROLLBACK,"maxRowsPerGroup",InventorySnapshot.MAX_ROWS,
            "evidenceSha256",evidenceSha256,"applicationImageSha256",applicationImageSha256,
            "compatibleRollbackImageSha256",compatibleRollbackImageSha256,
            "compatibilityEvidenceSha256",compatibilityEvidenceSha256);
    }
}
