package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.ToIntFunction;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

/** Complete, bounded topology projection; absence means no longer observed, not proven deletion. */
public record InventorySnapshot(Instant captureStartedAt, Instant captureCompletedAt, String schemaFingerprint,
        List<Address> addresses, List<Node> nodes, List<Device> devices,
        List<Attachment> attachments, List<Scheme> schemes) {
    public static final int MAX_ROWS = 10_000;
    public static final String MAPPING = "inventory-topology-v1";
    public record Address(int id, String name, Integer parentId) {}
    public record Node(int id, String name, Integer addressId, boolean hidden) {}
    public record Device(int id, String name, String serial, int typeId, String typeName,
            Integer modificationId, String modificationName, LocalDateTime lastVerification,
            LocalDateTime nextVerification) {}
    public record Attachment(int id, int nodeId, int deviceId) {}
    public record Scheme(int id, String name, int nodeId, int definitionId, Integer attachmentId,
            LocalDateTime start, LocalDateTime end, boolean excluded) {}

    public InventorySnapshot {
        if (captureStartedAt == null || captureCompletedAt == null || captureStartedAt.isAfter(captureCompletedAt)
                || schemaFingerprint == null || !schemaFingerprint.matches("[a-f0-9]{64}")) throw invalid();
        addresses = sorted(addresses, Address::id); nodes = sorted(nodes, Node::id);
        devices = sorted(devices, Device::id); attachments = sorted(attachments, Attachment::id);
        schemes = sorted(schemes, Scheme::id);
        var addressIds = index(addresses, Address::id);
        var nodeIds = index(nodes, Node::id);
        var deviceIds = index(devices, Device::id);
        var attachmentIds = index(attachments, Attachment::id);
        index(schemes, Scheme::id);
        for (var address : addresses) {
            text(address.name(), 500, true);
            var seen = new HashSet<Integer>();
            int length = 0;
            for (var current = address; current != null;) {
                if (!seen.add(current.id()) || seen.size() > 64) throw invalid();
                text(current.name(), 500, true);
                length += current.name().length() + (seen.size() == 1 ? 0 : 3);
                if (length > 2000) throw invalid();
                current = current.parentId() == null ? null : required(addressIds, current.parentId());
            }
        }
        for (var node : nodes) {
            text(node.name(), 500, true);
            if (node.addressId() != null) required(addressIds, node.addressId());
        }
        for (var device : devices) {
            text(device.name(), 500, true); text(device.serial(), 300, false);
            text(device.typeName(), 300, true); text(device.modificationName(), 300, false);
            if (device.typeId() <= 0 || (device.modificationId() == null) != (device.modificationName() == null)
                    || device.modificationId() != null && device.modificationId() <= 0) throw invalid();
        }
        var pairs = new HashSet<String>();
        for (var attachment : attachments) {
            required(nodeIds, attachment.nodeId()); required(deviceIds, attachment.deviceId());
            if (!pairs.add(attachment.nodeId() + "/" + attachment.deviceId())) throw invalid();
        }
        for (var scheme : schemes) {
            text(scheme.name(), 500, true); required(nodeIds, scheme.nodeId());
            if (scheme.definitionId() <= 0 || scheme.start() != null && scheme.end() != null && scheme.end().isBefore(scheme.start())) throw invalid();
            if (scheme.attachmentId() != null && required(attachmentIds, scheme.attachmentId()).nodeId() != scheme.nodeId()) throw invalid();
        }
    }
    private static <T> List<T> sorted(List<T> rows, ToIntFunction<T> id) {
        if (rows == null || rows.size() > MAX_ROWS || rows.stream().anyMatch(Objects::isNull)) throw invalid();
        return rows.stream().sorted(Comparator.comparingInt(id)).toList();
    }
    private static <T> Map<Integer, T> index(List<T> rows, ToIntFunction<T> id) {
        var values = new HashMap<Integer, T>();
        for (var row : rows) if (id.applyAsInt(row) <= 0 || values.put(id.applyAsInt(row), row) != null) throw invalid();
        return values;
    }
    private static <T> T required(Map<Integer,T> rows, int id) { var row = rows.get(id); if (row == null) throw invalid(); return row; }
    private static void text(String value, int limit, boolean required) {
        if (required && (value == null || value.isBlank()) || value != null && (value.length() > limit || value.indexOf('\0') >= 0)) throw invalid();
    }
    static ApiException invalid() { return failure("INVENTORY_SNAPSHOT_INVALID"); }
    static ApiException failure(String code) { return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, code, "Снимок реестра не опубликован. Предыдущие данные сохранены."); }
}
