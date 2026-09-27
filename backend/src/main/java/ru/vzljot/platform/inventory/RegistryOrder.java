package ru.vzljot.platform.inventory;

/** SQL fragments are selected only from this fixed enum, never from request text. */
enum RegistryOrder {
    ASC, DESC;
    static RegistryOrder from(String direction) { return "desc".equalsIgnoreCase(direction) ? DESC : ASC; }
    String comparison() { return this == DESC ? " < " : " > "; }
    String scope(String registry) { return registry + ":" + name().toLowerCase(java.util.Locale.ROOT); }
}
