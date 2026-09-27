package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;

class SavedViewSettingsTest {
    @Test void rejectsCrossResourceAndSecuritySettings() {
        for (var settings : java.util.List.of(Map.<String, Object>of("attached", true), Map.<String, Object>of("userId", "other"), Map.<String, Object>of("cursor", "old")))
            assertThatThrownBy(() -> SavedViewService.settings("UUTES", settings)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("DEVICES", Map.of("reviewState", "REVIEWED"))).isInstanceOf(ApiException.class);
    }
    @Test void validatesTypesAndBoundsAndPreservesFalse() {
        assertThatThrownBy(() -> SavedViewService.settings("DEVICES", Map.of("attached", "false"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("DEVICES", Map.of("q", "x".repeat(301)))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("UUTES", Map.of("reviewState", "ANY"))).isInstanceOf(ApiException.class);
        assertThat(SavedViewService.settings("DEVICES", Map.of("q", "  ", "attached", false))).containsExactlyEntriesOf(Map.of("attached", false));
    }
    @Test void validatesPersonalLayoutsAndProtectsIdentityColumns() {
        var layout = Map.<String, Object>of("density", "COMFORTABLE", "hiddenColumns", java.util.List.of("serial", "address"));
        assertThat(SavedViewService.settings("DEVICES", layout)).containsExactlyInAnyOrderEntriesOf(layout);
        assertThat(SavedViewService.settings("UUTES", Map.of("hiddenColumns", java.util.List.of()))).containsEntry("hiddenColumns", java.util.List.of());
        for (var invalid : java.util.List.of(
                Map.<String, Object>of("density", "DENSE"), Map.<String, Object>of("density", true),
                Map.<String, Object>of("hiddenColumns", "serial"),
                Map.<String, Object>of("hiddenColumns", java.util.List.of("serial", "serial")),
                Map.<String, Object>of("hiddenColumns", java.util.List.of("node")),
                Map.<String, Object>of("hiddenColumns", java.util.List.of("zhes")),
                Map.<String, Object>of("hiddenColumns", java.util.List.of(1))))
            assertThatThrownBy(() -> SavedViewService.settings("DEVICES", invalid)).isInstanceOf(ApiException.class);
        for (var identity : java.util.List.of("identity", "selection", "node", "scheme", "address"))
            assertThatThrownBy(() -> SavedViewService.settings("UUTES", Map.of("hiddenColumns", java.util.List.of(identity)))).isInstanceOf(ApiException.class);
    }
    @Test void validatesOrderAndWidthBounds() {
        var order = java.util.List.of("attachmentCount", "verification", "address", "type", "serial");
        var valid = Map.<String, Object>of("columnOrder", order, "columnWidths", Map.of("serial", 80, "address", 600));
        assertThat(SavedViewService.settings("DEVICES", valid)).containsExactlyInAnyOrderEntriesOf(valid);
        for (var invalid : java.util.List.of(
                Map.<String, Object>of("columnOrder", java.util.List.of("serial")),
                Map.<String, Object>of("columnOrder", java.util.List.of("serial", "serial", "address", "type", "verification")),
                Map.<String, Object>of("columnOrder", "serial"),
                Map.<String, Object>of("columnWidths", Map.of("identity", 300)),
                Map.<String, Object>of("columnWidths", Map.of("zhes", 300)),
                Map.<String, Object>of("columnWidths", Map.of("serial", 79)),
                Map.<String, Object>of("columnWidths", Map.of("serial", 601)),
                Map.<String, Object>of("columnWidths", Map.of("serial", 120.5)),
                Map.<String, Object>of("columnWidths", Map.of("serial", "120"))))
            assertThatThrownBy(() -> SavedViewService.settings("DEVICES", invalid)).isInstanceOf(ApiException.class);
        assertThat(SavedViewService.settings("UUTES", Map.of("columnOrder", java.util.List.of(), "columnWidths", Map.of())))
                .containsEntry("columnOrder", java.util.List.of()).containsEntry("columnWidths", Map.of());
    }
    @Test void validatesAttachmentStateAndRejectsMixedLegacyFilters() {
        assertThat(SavedViewService.settings("DEVICES", Map.of("attachmentState", "MULTIPLE")))
                .containsEntry("attachmentState", "MULTIPLE");
        for (var invalid : java.util.List.of(Map.<String,Object>of("attachmentState", "UNKNOWN"),
                Map.<String,Object>of("attachmentState", true),
                Map.<String,Object>of("attachmentState", "SINGLE", "attached", true)))
            assertThatThrownBy(() -> SavedViewService.settings("DEVICES", invalid)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("UUTES", Map.of("attachmentState", "MULTIPLE"))).isInstanceOf(ApiException.class);
    }
    @Test void persistsOnlyRecognizedSortDirectionsForBothRegistries() {
        for (var registry : java.util.List.of("DEVICES", "UUTES")) {
            assertThat(SavedViewService.settings(registry, Map.of("direction", "desc"))).containsEntry("direction", "desc");
            assertThatThrownBy(() -> SavedViewService.settings(registry, Map.of("direction", "random"))).isInstanceOf(ApiException.class);
        }
    }
}
