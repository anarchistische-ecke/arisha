package ru.vzljot.platform.integration;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import ru.vzljot.platform.inventory.InventoryDiagnosticsRepository;
import ru.vzljot.platform.inventory.InventoryProductionProperties;
import ru.vzljot.platform.pilot.PilotProperties;

class IntegrationRefreshHealthTest {
    static final Instant NOW=Instant.parse("2026-11-06T12:00:00Z");
    static Map<String,Double> fresh() {
        var values=new HashMap<String,Double>();
        for(var key:List.of("monitored","full_owners","fresh","owner_conflict","activation_conflict","snapshot_invalid",
                "failed","clock_invalid","runtime_clock_invalid","paused","stale","lease_expired","runtime_missing",
                "runtime_epoch_mismatch","epoch_mismatch","never_refreshed")) values.put(key,0.0);
        for(var key:List.of("monitored","full_owners","fresh")) values.put(key,2.0);
        values.put("snapshot_age",45.0);return values;
    }

    @Test void successfulAutomaticFullEvidenceCoversEveryInstallationAndUsesSuccessAge() {
        var values=fresh();var result=IntegrationRefreshHealth.full(values,true,true,true);
        assertThat(result.state()).isEqualTo("HEALTHY");assertThat(result.mode()).isEqualTo("AUTOMATIC");
        assertThat(result.monitoredInstallations()).isEqualTo(2);assertThat(result.sourceAgeSeconds()).isEqualTo(45);
        values.put("fresh",1.0);
        assertThat(IntegrationRefreshHealth.full(values,true,true,true).state()).isEqualTo("UNKNOWN");
        values.put("fresh",2.0);values.put("snapshot_age",180.0);
        assertThat(IntegrationRefreshHealth.full(values,true,true,true).state()).isEqualTo("STALE");
    }

    @ParameterizedTest @CsvSource({
        "owner_conflict,UNAVAILABLE,FULL_OWNER_CONFLICT", "activation_conflict,UNAVAILABLE,FULL_ACTIVATION_CONFLICT",
        "snapshot_invalid,UNAVAILABLE,FULL_SNAPSHOT_INVALID", "failed,UNAVAILABLE,FULL_REFRESH_FAILED",
        "clock_invalid,UNKNOWN,FULL_CLOCK_INVALID", "runtime_clock_invalid,UNKNOWN,FULL_CLOCK_INVALID",
        "paused,DEGRADED,FULL_PAUSED", "stale,STALE,FULL_REFRESH_STALE", "lease_expired,DEGRADED,FULL_LEASE_EXPIRED",
        "runtime_missing,DEGRADED,FULL_RUNTIME_MISSING", "runtime_epoch_mismatch,DEGRADED,FULL_RUNTIME_EPOCH_MISMATCH",
        "epoch_mismatch,UNKNOWN,FULL_EPOCH_MISMATCH", "never_refreshed,UNKNOWN,FULL_NOT_REFRESHED"
    })
    void oneBrokenInstallationCannotHideBehindAnotherFreshOne(String problem,String state,String reason) {
        var values=fresh();values.put(problem,1.0);values.put("fresh",1.0);
        var result=IntegrationRefreshHealth.full(values,true,true,true);
        assertThat(result.state()).isEqualTo(state);assertThat(result.reasonCode()).isEqualTo(reason);
    }

    @Test void disabledSchedulesAndSourcesCannotClaimAutomaticHealthyOperation() {
        assertThat(IntegrationRefreshHealth.full(fresh(),true,false,true).mode()).isEqualTo("MANUAL");
        assertThat(IntegrationRefreshHealth.full(fresh(),true,false,true).state()).isEqualTo("DEGRADED");
        assertThat(IntegrationRefreshHealth.full(fresh(),false,false,true).mode()).isEqualTo("DISABLED");
        assertThat(IntegrationRefreshHealth.full(fresh(),true,true,false).reasonCode()).isEqualTo("SOURCE_READ_DISABLED");
        var failed=fresh();failed.put("failed",1.0);
        assertThat(IntegrationRefreshHealth.full(failed,true,false,false).state()).isEqualTo("UNAVAILABLE");
    }

    @Test void missingOrInvalidAggregateCannotBecomeHealthy() {
        var values=fresh();values.put("snapshot_age",Double.NaN);
        assertThat(IntegrationRefreshHealth.full(values,true,true,true).state()).isEqualTo("UNKNOWN");
        values.put("monitored",Double.NaN);
        assertThatThrownBy(()->IntegrationRefreshHealth.full(values,true,true,true)).isInstanceOf(IllegalStateException.class);
    }

    @Test void readingModeIsIndependentAndStalenessUsesTheSuccessfulPublication() {
        var success=NOW.minusSeconds(299);
        assertThat(IntegrationRefreshHealth.readings(success,false,true,true,NOW).state()).isEqualTo("HEALTHY");
        assertThat(IntegrationRefreshHealth.readings(success,false,false,true,NOW).state()).isEqualTo("PILOT");
        assertThat(IntegrationRefreshHealth.readings(success,false,false,true,NOW).mode()).isEqualTo("MANUAL");
        assertThat(IntegrationRefreshHealth.readings(NOW.minusSeconds(300),false,true,true,NOW).state()).isEqualTo("STALE");
        assertThat(IntegrationRefreshHealth.readings(success,true,true,true,NOW).state()).isEqualTo("UNAVAILABLE");
        assertThat(IntegrationRefreshHealth.readings(null,false,true,true,NOW).state()).isEqualTo("UNKNOWN");
        assertThat(IntegrationRefreshHealth.readings(NOW.plusSeconds(31),false,true,true,NOW).reasonCode()).isEqualTo("PILOT_CLOCK_INVALID");
        assertThat(IntegrationRefreshHealth.readings(success,false,true,false,NOW).mode()).isEqualTo("DISABLED");
        assertThat(IntegrationRefreshHealth.readings(success,false,true,false,NOW).state()).isEqualTo("DEGRADED");
    }

    @Test void configuredSwitchesMatchProductionRegistrationWithoutStartingAnyScheduler() {
        var repository=mock(InventoryDiagnosticsRepository.class);when(repository.collect(NOW)).thenReturn(fresh());
        var jdbc=mock(JdbcTemplate.class);var environment=new MockEnvironment();environment.setActiveProfiles("production");
        var pilot=new PilotProperties(false,List.of(),null,null);
        var production=new InventoryProductionProperties(true,"","","");
        var source=new VzljotSqlProperties(true,"",1433,"","","","","");
        var automatic=new IntegrationRefreshHealth(repository,jdbc,pilot,production,source,environment,true,false);
        assertThat(automatic.collect(NOW).getFirst().mode()).isEqualTo("AUTOMATIC");
        assertThat(automatic.collect(NOW).getFirst().state()).isEqualTo("HEALTHY");
        var manual=new IntegrationRefreshHealth(repository,jdbc,pilot,production,source,environment,false,false);
        assertThat(manual.collect(NOW).getFirst().mode()).isEqualTo("MANUAL");
        environment.setActiveProfiles("dev");
        var inactive=new IntegrationRefreshHealth(repository,jdbc,pilot,production,source,environment,true,false);
        assertThat(inactive.collect(NOW).getFirst().mode()).isEqualTo("DISABLED");
        verifyNoInteractions(jdbc);
        when(repository.collect(NOW)).thenThrow(new IllegalStateException("local database unavailable"));
        assertThatThrownBy(()->automatic.collect(NOW)).isInstanceOf(IllegalStateException.class);
    }
}
