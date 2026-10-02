package ru.vzljot.platform.pilot;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record PilotSnapshot(List<Device> devices, List<Node> nodes, List<Address> addresses,
                            List<Attachment> attachments, List<Reading> readings, String schemaFingerprint) {
    public PilotSnapshot {
        devices=List.copyOf(devices); nodes=List.copyOf(nodes); addresses=List.copyOf(addresses);
        attachments=List.copyOf(attachments); readings=List.copyOf(readings);
    }
    public record Device(int id, String name, String serial, int typeId, String typeName) {}
    public record Node(int id, String name, Integer addressId) {}
    public record Address(int id, String name, Integer parentId) {}
    public record Attachment(int id, int nodeId, int deviceId) {}
    public record Reading(int deviceId, int sourceKey, Instant time, BigDecimal t1, BigDecimal t2) {}
}
