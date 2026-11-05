package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.util.Map;
import java.util.List;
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
        for (var identity : java.util.List.of("identity", "selection", "uute", "address"))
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
    @Test void validatesAndRetainsReferenceAndDateFiltersWithoutChangingOlderViews() {
        assertThat(SavedViewService.settings("UUTES",Map.of("zhes","  ЖЭС №2  ","rso","ГУП ТЭК")))
            .containsExactlyInAnyOrderEntriesOf(Map.of("zhes","ЖЭС №2","rso","ГУП ТЭК"));
        assertThat(SavedViewService.settings("DEVICES",Map.of("type","  Type  ","verificationFrom","2026-10-01","verificationTo","2026-10-02","verificationState","DATED")))
            .containsEntry("type","Type").containsEntry("verificationFrom","2026-10-01");
        for(var settings:java.util.List.of(Map.<String,Object>of("verificationFrom","2026-02-30"),Map.<String,Object>of("verificationState","MISSING","verificationFrom","2026-10-01"),
                Map.<String,Object>of("type",true),Map.<String,Object>of("verificationTo",123),Map.<String,Object>of("zhes","Other")))
            assertThatThrownBy(()->SavedViewService.settings("DEVICES",settings)).isInstanceOf(ApiException.class);
        assertThatThrownBy(()->SavedViewService.settings("UUTES",Map.of("verificationFrom","2026-10-01"))).isInstanceOf(ApiException.class);
        assertThat(SavedViewService.settings("DEVICES",Map.of())).isEmpty();
    }
    @Test void persistsOnlyRecognizedSortDirectionsForBothRegistries() {
        for (var registry : java.util.List.of("DEVICES", "UUTES")) {
            assertThat(SavedViewService.settings(registry, Map.of("direction", "desc"))).containsEntry("direction", "desc");
            assertThatThrownBy(() -> SavedViewService.settings(registry, Map.of("direction", "random"))).isInstanceOf(ApiException.class);
        }
    }
    @Test void preservesGroupPreferencesAndNormalizesLegacyIdentitySettings() {
        var legacy = Map.<String, Object>of("hiddenColumns", List.of("ordinal", "zhes", "rso", "deviceCount"),
                "columnOrder", List.of("rso", "reviewState", "zhes", "deviceCount", "ordinal"),
                "columnWidths", Map.of("ordinal", 120, "deviceCount", 140));
        assertThat(SavedViewService.settings("UUTES", legacy))
                .containsEntry("hiddenColumns", List.of("deviceCount"))
                .containsEntry("columnOrder", List.of("reviewState", "deviceCount"))
                .containsEntry("columnWidths", Map.of("deviceCount", 140));
        assertThat(SavedViewService.settings("UUTES", Map.of("collapsedGroups", List.of(), "columnOrder", List.of("node", "calculatorNumber"))))
                .containsEntry("collapsedGroups", List.of()).containsEntry("columnOrder", List.of("node", "calculatorNumber"));
        for (var groups : List.of(List.of("identity"), List.of("topology", "topology"), List.of(1)))
            assertThatThrownBy(() -> SavedViewService.settings("UUTES", Map.of("collapsedGroups", groups))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("DEVICES", Map.of("collapsedGroups", List.of("calculator")))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SavedViewService.settings("UUTES", Map.of("columnOrder", List.of("node", "node")))).isInstanceOf(ApiException.class);
    }
    @Test void retainsIssueSummaryLayoutSettingsOnlyForTheUuteRegistry() {
        var settings=Map.<String,Object>of("collapsedGroups",List.of("issues","reference"),
            "hiddenColumns",List.of("issueFaultSummary"),"columnOrder",List.of("issueMaterialNeed","issueFaultSummary"),
            "columnWidths",Map.of("issueMaterialNeed",280));
        assertThat(SavedViewService.settings("UUTES",settings)).containsAllEntriesOf(settings);
        assertThatThrownBy(()->SavedViewService.settings("DEVICES",Map.of("hiddenColumns",List.of("issueFaultSummary")))).isInstanceOf(ApiException.class);
    }

}
