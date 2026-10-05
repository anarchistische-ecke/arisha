package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InventoryHandoffReviewTest {
    InventoryHandoffReview review(UUID id,String fingerprint,String evidence,String app,String rollback,String proof) {
        return new InventoryHandoffReview(id,fingerprint,evidence,app,rollback,proof);
    }
    @Test void hashBindsInstallationProjectionEvidenceAndBothImageIdentities() {
        var id=UUID.randomUUID();var hashes=new String[]{"a".repeat(64),"b".repeat(64),"c".repeat(64),"d".repeat(64),"e".repeat(64)};
        var original=review(id,hashes[0],hashes[1],hashes[2],hashes[3],hashes[4]);
        assertThat(original.policyHash()).matches("[a-f0-9]{64}")
            .isEqualTo(review(id,hashes[0],hashes[1],hashes[2],hashes[3],hashes[4]).policyHash())
            .isNotEqualTo(review(UUID.randomUUID(),hashes[0],hashes[1],hashes[2],hashes[3],hashes[4]).policyHash());
        for(int i=0;i<hashes.length;i++) {
            var changed=hashes.clone();changed[i]="f".repeat(64);
            assertThat(review(id,changed[0],changed[1],changed[2],changed[3],changed[4]).policyHash()).isNotEqualTo(original.policyHash());
        }
        assertThat(original.metadata()).containsEntry("version",InventoryHandoffReview.VERSION)
            .containsEntry("maxRowsPerGroup",10_000).containsEntry("rollback",InventoryHandoffReview.ROLLBACK);
    }
    @Test void invalidEvidenceFailsWithFixedCodeWithoutReturningValues() {
        var hash="a".repeat(64);var id=UUID.randomUUID();
        for(String invalid:new String[]{null,"","a".repeat(63),"A".repeat(64),"private credential"})
            InventoryCaptureExecutorTest.fails("INVENTORY_HANDOFF_REVIEW_REQUIRED",()->review(id,invalid,hash,hash,hash,hash));
        InventoryCaptureExecutorTest.fails("INVENTORY_HANDOFF_REVIEW_REQUIRED",()->review(null,hash,hash,hash,hash,hash));
        InventoryCaptureExecutorTest.fails("INVENTORY_HANDOFF_REVIEW_REQUIRED",()->review(id,hash,hash,hash,hash,"private proof"));
    }
}
