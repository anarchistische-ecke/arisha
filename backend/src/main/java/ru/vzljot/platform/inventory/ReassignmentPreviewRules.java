package ru.vzljot.platform.inventory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.Link;
import ru.vzljot.platform.inventory.ReassignmentPreviewService.SchemeReference;

final class ReassignmentPreviewRules {
    private ReassignmentPreviewRules() {}

    static Result evaluate(UUID destinationNodeId, List<Link> current, List<SchemeReference> referencedSchemes) {
        Link retained = null;
        var removals = new ArrayList<Link>();
        var removedIds = new HashSet<UUID>();
        for (var link : current) {
            if (destinationNodeId.equals(link.nodeId())) {
                if (retained != null) throw new IllegalArgumentException("Duplicate destination attachment");
                retained = link;
            } else {
                removals.add(link);
                removedIds.add(link.id());
            }
        }

        var blockers = referencedSchemes.stream()
            .filter(reference -> inconsistent(reference) || removedIds.contains(reference.linkId())).toList();
        return new Result(retained, List.copyOf(removals), blockers, state(retained, removals, blockers));
    }

    private static State state(Link retained, List<Link> removals, List<SchemeReference> blockers) {
        if (blockers.stream().anyMatch(ReassignmentPreviewRules::inconsistent)) return State.SNAPSHOT_INCONSISTENT;
        if (!blockers.isEmpty()) return State.BLOCKED_BY_SCHEME;
        if (retained != null && removals.isEmpty()) return State.NO_CHANGE;
        return State.SOURCE_REVIEW_REQUIRED;
    }

    private static boolean inconsistent(SchemeReference reference) {
        return !reference.linkNodeId().equals(reference.schemeNodeId());
    }

    enum State {
        SNAPSHOT_INCONSISTENT, BLOCKED_BY_SCHEME, NO_CHANGE, SOURCE_REVIEW_REQUIRED,
        SOURCE_CHANGED, SOURCE_INCONSISTENT, BLOCKED_BY_PARAMETER, SOURCE_DEPENDENCIES_CHECKED
    }
    record Result(Link retained, List<Link> removals, List<SchemeReference> blockers, State state) {}
}
