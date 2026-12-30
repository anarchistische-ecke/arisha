package ru.vzljot.platform.inventory;

import static ru.vzljot.platform.inventory.InventoryModels.*;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.ApiPage;

@Service
class InventoryService {
    private final InventoryRepository repository;
    private final InventoryWarnings warnings;

    InventoryService(InventoryRepository repository, InventoryWarnings warnings) {
        this.repository = repository;
        this.warnings = warnings;
    }

    ApiPage<AddressSummary> addresses(String query, String cursor, int limit, String sort, String direction) {
        validatePaging(limit);
        validateSort(sort, direction, "name");
        var normalized = normalize(query);
        var slice = repository.addresses(normalized, PageCursor.decode(cursor), limit);
        var updatedAt = latest(slice.items().stream().map(AddressSummary::sourceUpdatedAt).toList());
        return new ApiPage<>(slice.items(), slice.nextCursor(), repository.addressCount(normalized),
                updatedAt, warnings.forSnapshot(updatedAt));
    }

    AddressDetail address(UUID id) {
        return repository.address(id).orElseThrow(() -> notFound("Адрес не найден."));
    }

    ApiPage<NodeSummary> nodesForAddress(UUID addressId, String cursor, int limit) {
        validatePaging(limit);
        address(addressId);
        var slice = repository.nodesForAddress(addressId, PageCursor.decode(cursor), limit);
        var updatedAt = latest(slice.items().stream().map(NodeSummary::sourceUpdatedAt).toList());
        return new ApiPage<>(slice.items(), slice.nextCursor(), repository.nodeCountForAddress(addressId),
                updatedAt, warnings.forSnapshot(updatedAt));
    }

    NodeDetail node(UUID id) {
        return repository.node(id).orElseThrow(() -> notFound("Узел Vzljot не найден."));
    }

    MeteringSchemeSummary scheme(UUID id) {
        return repository.scheme(id).orElseThrow(() -> notFound("Схема измерения не найдена."));
    }

    ApiPage<UuteSummary> uutes(String query, String zhes, String rso, String reviewState,
                               String cursor, int limit, String sort, String direction) {
        return uutes(query, zhes, rso, reviewState, cursor, limit, sort, direction,
                new UuteWorkFilter(null, null, null, null));
    }

    ApiPage<UuteSummary> uutes(String query, String zhes, String rso, String reviewState,
                               String cursor, int limit, String sort, String direction, UuteWorkFilter work) {
        validatePaging(limit);
        var field = UuteSort.parse(sort);
        validateSort(sort, direction, field.field, true);
        var order = RegistryOrder.from(direction);
        var normalizedState = normalizeReviewState(reviewState);
        var normalized = normalize(query);
        var slice = repository.uutes(normalized, blankToNull(zhes), blankToNull(rso), normalizedState,
                work, PageCursor.decode(cursor, field.scope(order)), limit, field, order);
        var updatedAt = latest(slice.items().stream().map(UuteSummary::sourceUpdatedAt).toList());
        var notices=new java.util.ArrayList<>(warnings.forSnapshot(updatedAt));
        if(slice.items().isEmpty() && repository.initialUuteImportPending())
            notices.add(new ApiPage.Warning("UUTE_INITIAL_IMPORT_PENDING",
                "Первоначальный импорт УУТЭ ещё не выполнен. Подключение Vzljot само по себе не создаёт записи реестра."));
        return new ApiPage<>(slice.items(), slice.nextCursor(),
                repository.uuteCount(normalized, blankToNull(zhes), blankToNull(rso), normalizedState, work),
                updatedAt, List.copyOf(notices));
    }

    UuteDetail uute(UUID id) {
        return repository.uute(id).orElseThrow(() -> notFound("УУТЭ не найден."));
    }

    ApiPage<DeviceSummary> devicesForUute(UUID id) {
        var detail = uute(id);
        var updatedAt = latest(detail.devices().stream().map(DeviceSummary::sourceUpdatedAt).toList());
        return new ApiPage<>(detail.devices(), null, (long) detail.devices().size(), updatedAt,
                warnings.forSnapshot(updatedAt));
    }

    ApiPage<DeviceSummary> devices(String query, String type, Boolean attached, String attachmentState, String cursor,
                                   int limit, String sort, String direction) {
        return devices(query,type,attached,attachmentState,cursor,limit,sort,direction,null,null,null);
    }

    ApiPage<DeviceSummary> devices(String query,String type,Boolean attached,String attachmentState,
            String cursor,int limit,String sort,String direction,String verificationFrom,String verificationTo,String verificationState) {
        var verification=VerificationFilter.parse(verificationFrom,verificationTo,verificationState);
        validatePaging(limit);
        validateSort(sort, direction, "name", true);
        var order = RegistryOrder.from(direction);
        var normalized = normalize(query);
        var state = AttachmentState.parse(attachmentState, attached);
        var page = repository.devices(normalized, blankToNull(type), attached, state,
                PageCursor.decode(cursor, order.scope("devices")), limit, order, verification);
        var updatedAt = latest(page.items().stream().map(DeviceSummary::sourceUpdatedAt).toList());
        return new ApiPage<>(page.items(), page.nextCursor(), page.total(),
                updatedAt, warnings.forSnapshot(updatedAt));
    }

    DeviceDetail device(UUID id) {
        return repository.device(id).orElseThrow(() -> notFound("Прибор не найден."));
    }

    private void validatePaging(int limit) {
        if (limit < 1 || limit > 100) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_PAGE_LIMIT",
                    "Размер страницы должен быть от 1 до 100.");
        }
    }

    private void validateSort(String sort, String direction, String supportedSort) {
        validateSort(sort, direction, supportedSort, false);
    }

    private void validateSort(String sort, String direction, String supportedSort, boolean descendingSupported) {
        if (sort != null && !sort.isBlank() && !supportedSort.equals(sort)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_SORT_FIELD",
                    "Поле сортировки не поддерживается для этого списка.");
        }
        if (direction != null && !direction.isBlank() && !"asc".equalsIgnoreCase(direction)
                && !(descendingSupported && "desc".equalsIgnoreCase(direction))) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_SORT_DIRECTION",
                    "Направление сортировки не поддерживается для этого списка.");
        }
    }

    private String normalizeReviewState(String state) {
        if (state == null || state.isBlank()) {
            return null;
        }
        var normalized = state.toUpperCase(Locale.ROOT);
        if (!List.of("REVIEWED", "AMBIGUOUS").contains(normalized)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "UNSUPPORTED_FILTER_VALUE",
                    "Неизвестное состояние сопоставления УУТЭ.");
        }
        return normalized;
    }

    private Instant latest(List<Instant> values) {
        return values.stream().filter(value -> value != null).max(Comparator.naturalOrder()).orElse(null);
    }

    private String normalize(String value) {
        return value == null ? "" : value.strip();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", message);
    }
}

