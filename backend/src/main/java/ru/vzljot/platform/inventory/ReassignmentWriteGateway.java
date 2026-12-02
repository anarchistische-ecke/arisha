package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.CommandPlan;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.ExpectedLink;

/** Boundary for an installed adapter with an approved reassignment write contract. */
interface ReassignmentWriteGateway {
    Optional<String> approvedContract(UUID installationId);

    /**
     * Within the approved source transaction, recheck the contract, expected links and
     * removal dependencies before applying the plan. Bound source work by the deadline.
     * APPLIED requires committed readback of all device links for this attempt. STALE
     * requires proof that this attempt committed no mutation.
     */
    Result applyAndVerify(Attempt attempt);

    /**
     * Inspects retained evidence for the exact settled attempt without writing. A current
     * attachment match alone proves neither disposition. Bound every read by the deadline.
     */
    default Optional<ReviewEvidence> inspect(Attempt attempt) {
        return Optional.empty();
    }

    record Attempt(UUID commandId, UUID attemptId, String contractSha256, Instant deadline, CommandPlan plan) {}
    record Result(Outcome outcome, List<ExpectedLink> readback, String evidenceSha256) {}
    enum Outcome { APPLIED, STALE, UNCERTAIN }
    enum Disposition { APPLIED, NOT_APPLIED }
    record ReviewEvidence(Disposition disposition, List<ExpectedLink> readback, String evidenceSha256) {}
}
