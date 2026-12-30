package ru.vzljot.platform.inventory;

import static ru.vzljot.platform.inventory.InventoryModels.*;

import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiPage;

@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasAuthority('inventory.read')")
class InventoryController {
    private final InventoryService service;

    InventoryController(InventoryService service) {
        this.service = service;
    }

    @GetMapping("/addresses")
    ApiPage<AddressSummary> addresses(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String direction) {
        return service.addresses(q, cursor, limit, sort, direction);
    }

    @GetMapping("/addresses/{id}")
    AddressDetail address(@PathVariable UUID id) {
        return service.address(id);
    }

    @GetMapping("/addresses/{id}/nodes")
    ApiPage<NodeSummary> addressNodes(@PathVariable UUID id,
                                      @RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "50") int limit) {
        return service.nodesForAddress(id, cursor, limit);
    }

    @GetMapping("/nodes/{id}")
    NodeDetail node(@PathVariable UUID id) {
        return service.node(id);
    }

    @GetMapping("/metering-schemes/{id}")
    MeteringSchemeSummary meteringScheme(@PathVariable UUID id) {
        return service.scheme(id);
    }

    @GetMapping("/uutes")
    ApiPage<UuteSummary> uutes(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String zhes,
            @RequestParam(required = false) String rso,
            @RequestParam(required = false) String reviewState,
            @RequestParam(required = false) String operationalState,
            @RequestParam(required = false) String readiness,
            @RequestParam(required = false) String communicationState,
            @RequestParam(required = false) String issueState,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String direction) {
        return service.uutes(q, zhes, rso, reviewState, cursor, limit, sort, direction,
                new UuteWorkFilter(operationalState, readiness, communicationState, issueState));
    }

    @GetMapping("/uutes/{id}")
    UuteDetail uute(@PathVariable UUID id) {
        return service.uute(id);
    }

    @GetMapping("/uutes/{id}/devices")
    ApiPage<DeviceSummary> uuteDevices(@PathVariable UUID id) {
        return service.devicesForUute(id);
    }

    @GetMapping("/devices")
    ApiPage<DeviceSummary> devices(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean attached,
            @RequestParam(required = false) String attachmentState,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) String verificationFrom,
            @RequestParam(required = false) String verificationTo,
            @RequestParam(required = false) String verificationState) {
        return service.devices(q, type, attached, attachmentState, cursor, limit, sort, direction, verificationFrom, verificationTo, verificationState);
    }

    @GetMapping("/devices/{id}")
    DeviceDetail device(@PathVariable UUID id) {
        return service.device(id);
    }
}

