package ru.vzljot.platform.sheetbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import ru.vzljot.platform.common.ApiException;
import tools.jackson.databind.ObjectMapper;

class SheetShadowControllerTest {
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SheetShadowIntake> provider = mock(ObjectProvider.class);
    private final SheetShadowController controller = new SheetShadowController(provider, new ObjectMapper());

    @Test
    void disabledIntakeRefusesRequestsBeforeReadingTheBody() {
        var request = mock(HttpServletRequest.class);
        assertThatThrownBy(controller::status).isInstanceOfSatisfying(ApiException.class, error -> {
            assertThat(error.status()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(error.code()).isEqualTo("SHEET_SHADOW_DISABLED");
        });
        assertThatThrownBy(() -> controller.ingest(null, 2, request))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> controller.conflicts(1, 10))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("SHEET_SHADOW_DISABLED"));
        verifyNoInteractions(request);
    }

    @Test
    void rejectsTrailingDataBeforeCallingTheIntake() {
        var intake = mock(SheetShadowIntake.class);
        when(provider.getIfAvailable()).thenReturn(intake);
        var request = new MockHttpServletRequest();
        request.setContent("[] {}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThatThrownBy(() -> controller.ingest(null, 2, request))
            .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo("SHEET_SHADOW_INVALID"));
        verifyNoInteractions(intake);
    }
}
