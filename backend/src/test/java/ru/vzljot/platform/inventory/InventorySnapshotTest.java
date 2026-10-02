package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;

class InventorySnapshotTest {
    static final Instant NOW=Instant.parse("2026-10-02T01:00:00Z");
    static final String FINGERPRINT="a".repeat(64);
    static InventorySnapshot snapshot(List<InventorySnapshot.Address> addresses,List<InventorySnapshot.Node> nodes,
            List<InventorySnapshot.Device> devices,List<InventorySnapshot.Attachment> attachments,List<InventorySnapshot.Scheme> schemes) {
        return new InventorySnapshot(NOW,NOW,FINGERPRINT,addresses,nodes,devices,attachments,schemes);
    }
    static InventorySnapshot.Device device(int id) { return new InventorySnapshot.Device(id,"Fixture "+id,"SER-"+id,1,"Fixture type",null,null,null,null); }
    static void invalid(Runnable action) { assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code()).isEqualTo("INVENTORY_SNAPSHOT_INVALID")); }
    @Test void immutableSortedCompleteProjectionAllowsZeroAndMultipleAttachments() {
        var input=new ArrayList<>(List.of(device(2),device(1),device(3)));
        var s=snapshot(List.of(),List.of(new InventorySnapshot.Node(2,"Two",null,false),new InventorySnapshot.Node(1,"One",null,true)),input,
                List.of(new InventorySnapshot.Attachment(2,2,1),new InventorySnapshot.Attachment(1,1,1)),List.of());
        input.clear();
        assertThat(s.devices()).extracting(InventorySnapshot.Device::id).containsExactly(1,2,3);
        assertThat(s.attachments()).hasSize(2);
        assertThatThrownBy(()->s.devices().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void rejectsDuplicateIdsIncludingSchemesAndNonPositiveIds() {
        invalid(()->snapshot(List.of(),List.of(),List.of(device(1),device(1)),List.of(),List.of()));
        invalid(()->snapshot(List.of(new InventorySnapshot.Address(0,"Name",null)),List.of(),List.of(),List.of(),List.of()));
        var node=new InventorySnapshot.Node(1,"Node",null,false);
        var scheme=new InventorySnapshot.Scheme(1,"Scheme",1,1,null,null,null,false);
        invalid(()->snapshot(List.of(),List.of(node),List.of(),List.of(),List.of(scheme,scheme)));
    }
    @Test void rejectsMissingHierarchyCyclesAndOverlongPaths() {
        invalid(()->snapshot(List.of(new InventorySnapshot.Address(1,"One",2)),List.of(),List.of(),List.of(),List.of()));
        invalid(()->snapshot(List.of(new InventorySnapshot.Address(1,"One",2),new InventorySnapshot.Address(2,"Two",1)),List.of(),List.of(),List.of(),List.of()));
        var addresses=new ArrayList<InventorySnapshot.Address>();
        for(int i=1;i<=5;i++) addresses.add(new InventorySnapshot.Address(i,"x".repeat(500),i==1?null:i-1));
        invalid(()->snapshot(addresses,List.of(),List.of(),List.of(),List.of()));
    }
    @Test void rejectsBrokenRelationshipsDuplicatePairsAndCrossNodeSchemes() {
        var nodes=List.of(new InventorySnapshot.Node(1,"One",null,false),new InventorySnapshot.Node(2,"Two",null,false));
        invalid(()->snapshot(List.of(),nodes,List.of(device(1)),List.of(new InventorySnapshot.Attachment(1,1,2)),List.of()));
        invalid(()->snapshot(List.of(),nodes,List.of(device(1)),List.of(new InventorySnapshot.Attachment(1,1,1),new InventorySnapshot.Attachment(2,1,1)),List.of()));
        invalid(()->snapshot(List.of(),nodes,List.of(device(1)),List.of(new InventorySnapshot.Attachment(1,1,1)),List.of(new InventorySnapshot.Scheme(1,"Scheme",2,1,1,null,null,false))));
    }
    @Test void rejectsOversizedIncompleteAndUnsafeTextWithoutEchoingSource() {
        invalid(()->snapshot(List.of(),List.of(),Collections.nCopies(InventorySnapshot.MAX_ROWS+1,device(1)),List.of(),List.of()));
        invalid(()->snapshot(null,List.of(),List.of(),List.of(),List.of()));
        invalid(()->snapshot(List.of(new InventorySnapshot.Address(1,"private\0value",null)),List.of(),List.of(),List.of(),List.of()));
        assertThatThrownBy(()->snapshot(List.of(new InventorySnapshot.Address(1,"private\0value",null)),List.of(),List.of(),List.of(),List.of()))
                .hasMessageNotContaining("private");
    }
}
