package ru.vzljot.platform.reporting;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Implemented only by an adapter approved for the installed Vzljot build and its write identity. */
interface VerificationWriteGateway {
    /** Returns the locally verified capability fingerprint for the exact set of installations. */
    Optional<String> approvedContract(Set<UUID> installations);

    /**
     * Checks the approved source fingerprint and expected dates under a source lock. APPLIED requires
     * a post-commit readback and a digest of evidence for this attempt. STALE requires proof that no
     * write occurred. All other outcomes are uncertain. The adapter must bound I/O by the deadline.
     */
    Result applyAndVerify(Attempt attempt);

    record Attempt(UUID commandId, UUID attemptId, String contractSha256, Instant deadline,
                   VerificationExecutionPlans.Step step) {}

    /**
     * Reads retained source evidence for the exact attempt. Matching dates alone cannot establish
     * who wrote them, and unchanged dates alone cannot rule out a write. This method must not write.
     * The adapter must bound every read by the supplied deadline.
     */
    default Optional<ReviewEvidence> inspect(Attempt attempt) {
        return Optional.empty();
    }

    enum Disposition { APPLIED, NOT_APPLIED }
    record ReviewEvidence(Disposition disposition, String evidenceSha256) {}

    enum Outcome { APPLIED, STALE, UNCERTAIN }
    record Result(Outcome outcome, String evidenceSha256) {}
}
