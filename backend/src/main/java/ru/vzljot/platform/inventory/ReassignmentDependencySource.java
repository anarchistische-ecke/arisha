package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

interface ReassignmentDependencySource {
    Evidence inspect(UUID installationId, int deviceId, int destinationNodeId);

    record Link(int attachmentId, int nodeId, boolean schemeReference, boolean parameterReference,
                boolean inconsistentSchemeNode) {}
    record Evidence(boolean targetExists, List<Link> links, Instant checkedAt) {}
}
