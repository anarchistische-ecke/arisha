package ru.vzljot.platform.inventory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

final class InventoryModels {
    private InventoryModels() {}

    record AddressSummary(UUID id, int vzljotAddressId, String name, String fullPath,
                          UUID parentId, int childCount, int nodeCount, Instant sourceUpdatedAt) {}

    record AddressDetail(UUID id, int vzljotAddressId, String name, String fullPath,
                         UUID parentId, Integer parentVzljotAddressId, boolean active,
                         int childCount, int nodeCount, Instant sourceUpdatedAt, Instant observedAt) {}

    record NodeSummary(UUID id, int vzljotNodeId, UUID addressId, String name, String type,
                       boolean hidden, int meteringSchemeCount, int attachedDeviceCount,
                       Instant sourceUpdatedAt) {}

    record NodeDetail(UUID id, int vzljotNodeId, UUID addressId, String addressPath,
                      Integer vzljotConsumerId, String name, String type, String note,
                      boolean hidden, int meteringSchemeCount, int attachedDeviceCount,
                      Integer sourceRowVersion, boolean active,
                      Instant sourceUpdatedAt, Instant observedAt,
                      List<MeteringSchemeSummary> meteringSchemes) {}

    record MeteringSchemeSummary(UUID id, int vzljotMeasureSchemeId, UUID nodeId,
                                 int vzljotSchemeDefinitionId, Integer vzljotNodeEquipId,
                                 String name, LocalDate activeFrom, LocalDate activeTo,
                                 boolean excluded, boolean active, Instant sourceUpdatedAt) {}

    record UuteSummary(UUID id, Integer legacyOrdinal, String address, String zhes, String rso,
                       String nodeName, int vzljotNodeId, String schemeName,
                       Integer vzljotMeasureSchemeId, String reviewState, int deviceCount,
                       int version, Instant sourceUpdatedAt, ReferenceProfile reference,
                       String mappingSource, Instant reviewedAt, String operationalStateLabel,
                       String readinessLabel, String communicationStateLabel) {}

    record UuteDetail(UUID id, String reviewState, String mappingSource, Instant reviewedAt,
                      int version, ReferenceProfile reference, NodeIdentity node,
                      MeteringSchemeSummary meteringScheme, List<DeviceSummary> devices,
                      Instant sourceUpdatedAt) {}

    record ReferenceProfile(Integer legacyOrdinal, String contractNumber, String settlementCenter,
                            String zhes, String rso, String rawSheetAddress, String gupTekAddress,
                            String twoKAddress, String eircErpAddress, String twoKHeatCenterType,
                            String rawCalculatorNumber, String siCode, String calculatorTypeText,
                            String sourceSheetName, Integer sourceRowNumber) {}

    record NodeIdentity(UUID id, int vzljotNodeId, String name, String type,
                        UUID addressId, int vzljotAddressId, String addressPath) {}

    record DeviceSummary(UUID id, int vzljotDeviceId, String name, String serial,
                         String type, String modification, LocalDate lastVerificationDate,
                         LocalDate nextVerificationDate, int attachmentCount,
                         String primaryAddress, Instant sourceUpdatedAt) {}

    record DeviceDetail(UUID id, int vzljotDeviceId, String name, String serial,
                        String normalizedSerial, Integer vzljotTypeId, String type,
                        Integer vzljotModificationId, String modification,
                        LocalDate lastVerificationDate, LocalDate nextVerificationDate,
                        int attachmentCount, String primaryAddress, boolean active,
                        Instant sourceUpdatedAt, Instant observedAt,
                        List<DeviceLocation> currentAttachments) {}

    record DeviceLocation(UUID nodeEquipId, int vzljotNodeEquipId, UUID nodeId, int vzljotNodeId,
                          String nodeName, UUID addressId, String addressPath,
                          UUID uuteId, Instant observedAt) {}
}
