package ru.vzljot.platform.pilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import ru.vzljot.platform.common.ApiException;

@ExtendWith(OutputCaptureExtension.class)
class PilotRefreshLoggingTest {
    @Test void exposesReasonWithoutSourceOrCredentialDetails(CapturedOutput output) {
        var service = mock(PilotService.class);
        when(service.refreshScheduled()).thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PILOT_UNITS_CHANGED", "private-source-password=SECRET"));
        new PilotRefreshScheduler(service).refresh();
        assertThat(output.getAll()).contains("reason=PILOT_UNITS_CHANGED").doesNotContain("SECRET");
    }
    @Test void exposesOnlySqlStateForPublicationFailure(CapturedOutput output) {
        var service = mock(PilotService.class);
        when(service.refreshScheduled()).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("private-source-password=SECRET", new java.sql.SQLException("SECRET", "42501")));
        new PilotRefreshScheduler(service).refresh();
        assertThat(output.getAll()).contains("reason=SNAPSHOT_PUBLICATION_FAILED", "sqlState=42501").doesNotContain("SECRET");
    }
}
