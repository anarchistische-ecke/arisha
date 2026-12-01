package ru.vzljot.platform.reporting;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** A write adapter can publish its approved, locally verified deployment contract for these installations. */
interface VerificationWritePermit {
    Optional<String> approvedContract(Set<UUID> installations);
}
