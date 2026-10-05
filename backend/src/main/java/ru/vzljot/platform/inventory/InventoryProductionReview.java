package ru.vzljot.platform.inventory;

import java.util.*;
import ru.vzljot.platform.common.Sha256;

/** Native permit descriptor. Approval provenance is checked before permitting runtime use. */
public record InventoryProductionReview(UUID installation,String projectionFingerprint,String evidenceSha256,
        String applicationImageSha256,String compatibleRollbackImageSha256,String compatibilityEvidenceSha256,
        String sourceIdentitySha256,String scopeDateDecisionSha256,String legacyRetirementEvidenceSha256,String permitSha256) {
    public static final String VERSION="inventory-production-handoff-v1";
    public InventoryProductionReview {
        if(installation==null) throw invalid();
        for(var hash:new String[]{projectionFingerprint,evidenceSha256,applicationImageSha256,compatibleRollbackImageSha256,
                compatibilityEvidenceSha256,sourceIdentitySha256,scopeDateDecisionSha256,legacyRetirementEvidenceSha256,permitSha256})
            if(hash==null || !hash.matches("[a-f0-9]{64}")) throw invalid();
    }
    public String policyHash() {
        return Sha256.hex(String.join("|",List.of(VERSION,installation.toString(),InventorySnapshot.MAPPING,
            InventoryHandoffReview.SCOPE,InventoryHandoffReview.DATES,InventoryHandoffReview.ROLLBACK,
            Integer.toString(InventorySnapshot.MAX_ROWS),projectionFingerprint,evidenceSha256,applicationImageSha256,
            compatibleRollbackImageSha256,compatibilityEvidenceSha256,sourceIdentitySha256,scopeDateDecisionSha256,
            legacyRetirementEvidenceSha256,permitSha256)));
    }
    Map<String,Object> metadata() {
        var result=new LinkedHashMap<String,Object>();
        result.putAll(new InventoryHandoffReview(installation,projectionFingerprint,evidenceSha256,applicationImageSha256,
            compatibleRollbackImageSha256,compatibilityEvidenceSha256).metadata());
        result.put("version",VERSION);result.put("sourceIdentitySha256",sourceIdentitySha256);
        result.put("scopeDateDecisionSha256",scopeDateDecisionSha256);
        result.put("legacyRetirementEvidenceSha256",legacyRetirementEvidenceSha256);result.put("permitSha256",permitSha256);
        return Map.copyOf(result);
    }
    static ru.vzljot.platform.common.ApiException invalid() { return InventorySnapshot.failure("INVENTORY_PRODUCTION_PERMIT_INVALID"); }
}
