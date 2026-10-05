package ru.vzljot.platform.inventory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Shared local audit predicate, also consumed by host monitoring. Never authorizes live activation. */
final class InventoryActivationAudit {
    static final String VALID=load("activation-audit.sql");
    static final String SOURCE_VALID=load("activation-source.sql");
    private static String load(String name) {
        try(var input=InventoryActivationAudit.class.getResourceAsStream("/inventory/"+name)) {
            if(input==null) throw new IllegalStateException("Inventory activation audit contract missing");
            return new String(input.readAllBytes(),StandardCharsets.UTF_8).strip();
        } catch(IOException failure) { throw new IllegalStateException("Inventory activation audit contract unavailable",failure); }
    }
}
