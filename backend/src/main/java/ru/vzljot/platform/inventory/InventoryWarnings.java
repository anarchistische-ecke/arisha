package ru.vzljot.platform.inventory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.common.ApiPage;
import ru.vzljot.platform.integration.IntegrationProperties;

@Component
class InventoryWarnings {
    private final IntegrationProperties properties;
    private final Clock clock;

    InventoryWarnings(IntegrationProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    List<ApiPage.Warning> forSnapshot(Instant updatedAt) {
        var warnings = new ArrayList<ApiPage.Warning>();
        if (!properties.vzljotReadEnabled()) {
            warnings.add(new ApiPage.Warning("LIVE_SOURCE_DISABLED",
                    "Автоматическое обновление Vzljot отключено; показан сохранённый снимок."));
        }
        if (updatedAt != null && updatedAt.isBefore(clock.instant().minus(Duration.ofMinutes(10)))) {
            warnings.add(new ApiPage.Warning("SOURCE_SNAPSHOT_STALE",
                    "Снимок Vzljot старше десяти минут."));
        }
        return List.copyOf(warnings);
    }
}

