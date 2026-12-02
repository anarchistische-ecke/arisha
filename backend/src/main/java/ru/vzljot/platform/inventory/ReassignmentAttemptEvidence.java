package ru.vzljot.platform.inventory;

import java.util.Optional;
import java.util.UUID;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.Attempt;
import ru.vzljot.platform.inventory.ReassignmentWriteGateway.ReviewEvidence;

/** Installed read-only recovery capability for attempts under a reviewed procedure. */
interface ReassignmentAttemptEvidence {
    /** Local check of the approved installed recovery procedure, without contacting the source. */
    boolean supports(UUID installation, String recoveryEvidenceSha256);

    /** Returns evidence specific to the settled attempt. Bound every source read by its deadline. */
    Optional<ReviewEvidence> inspect(Attempt attempt);
}
