package ru.vzljot.platform.inventory;

/** Internal adapter port. A fingerprint is evidence, not authority to enable live ingestion. */
public interface InventorySourceGateway {
    InventorySnapshot capture(String reviewedProjectionFingerprint);
}
