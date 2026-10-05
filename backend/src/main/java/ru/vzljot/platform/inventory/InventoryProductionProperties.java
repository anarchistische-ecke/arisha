package ru.vzljot.platform.inventory;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.inventory.production")
public record InventoryProductionProperties(boolean enabled,String permitFile,String permitSha256,String runningImageSha256) {
    @Override public String toString() { return "InventoryProductionProperties[redacted]"; }
}
