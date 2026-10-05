package ru.vzljot.platform.inventory;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import ru.vzljot.platform.integration.VzljotSqlConnection;

@Configuration(value="inventoryProductionSourceConfiguration",proxyBeanMethods=false)
@Profile("production")
@ConditionalOnProperty(name="app.inventory.production.enabled",havingValue="true")
class InventoryProductionSource {
    @Bean("inventoryProductionSource")
    InventorySourceGateway source(InventoryProductionPermit permit,VzljotSqlConnection sql,Clock clock) {
        permit.review();
        return new MssqlInventoryGateway(sql,clock);
    }
}
