package ru.vzljot.platform.identity;

import java.util.Set;

public enum RoleCode {
    VIEWER(set("inventory.read", "readings.read", "reports.download")),
    OPERATOR(set("inventory.read", "readings.read", "reports.download",
            "operations.edit", "issues.edit", "issues.assign")),
    DEVICE_MANAGER(set("inventory.read", "readings.read", "readings.export", "reports.download",
            "device.edit", "device.reassign")),
    REPORT_MANAGER(set("inventory.read", "readings.read", "readings.export", "reports.run",
            "reports.schedule", "reports.download", "verification.bulk")),
    ADMINISTRATOR(set("inventory.read", "readings.read", "readings.export", "operations.edit",
            "issues.edit", "issues.assign", "device.edit", "device.reassign", "reports.run",
            "reports.schedule", "reports.download", "verification.bulk", "users.manage",
            "dictionaries.manage", "integrations.manage", "inventory.import", "sheet_conflicts.resolve"));

    private final Set<String> permissions;

    RoleCode(Set<String> permissions) {
        this.permissions = permissions;
    }

    public Set<String> permissions() {
        return permissions;
    }

    private static Set<String> set(String... values) {
        return Set.of(values);
    }
}
