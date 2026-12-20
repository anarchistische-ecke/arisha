package ru.vzljot.platform.pilot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Automatic observation is scoped to the same allowlisted pilot as manual refresh. */
@Component
@ConditionalOnProperty(name = {"app.pilot.enabled", "app.pilot.auto-refresh-enabled"}, havingValue = "true")
class PilotRefreshScheduler {
    private static final Logger log = LoggerFactory.getLogger(PilotRefreshScheduler.class);
    private final PilotService pilot;
    PilotRefreshScheduler(PilotService pilot) { this.pilot = pilot; }

    @Scheduled(fixedDelayString = "${app.pilot.refresh-delay-ms:120000}", initialDelayString = "${app.pilot.refresh-initial-delay-ms:30000}")
    void refresh() {
        try {
            pilot.refreshScheduled();
        } catch (RuntimeException failure) {
            // PilotService retains the last good snapshot and publishes a sanitized failure status.
            var reason = failure instanceof ru.vzljot.platform.common.ApiException api ? api.code()
                    : failure instanceof org.springframework.dao.DataAccessException ? "SNAPSHOT_PUBLICATION_FAILED" : "PILOT_REFRESH_FAILED";
            String sqlState = "UNKNOWN";
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && sql.getSQLState() != null
                        && sql.getSQLState().matches("[A-Z0-9]{5}")) { sqlState = sql.getSQLState(); break; }
            }
            log.warn("Automatic pilot refresh failed; last successful snapshot retained; reason={} sqlState={}", reason, sqlState);
        }
    }
}
