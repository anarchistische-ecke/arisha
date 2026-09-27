package ru.vzljot.platform.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.vzljot.platform.common.ApiException;

class PageCursorTest {
    @Test
    void roundTripsUnicodeKeysAndStableId() {
        var id = UUID.fromString("70000000-0000-0000-0000-000000000001");
        var encoded = PageCursor.encode("маршала казакова", id);

        assertThat(PageCursor.decode(encoded)).isEqualTo(new PageCursor("маршала казакова", id));
    }

    @Test
    void rejectsOpaqueGarbage() {
        assertThatThrownBy(() -> PageCursor.decode("not-a-valid-cursor"))
                .isInstanceOf(ApiException.class)
                .extracting("code")
                .isEqualTo("INVALID_CURSOR");
    }
    @Test void scopesRegistryCursorsToDirectionAndResource() {
        var id = UUID.randomUUID();
        var encoded = PageCursor.encode("same", id, "devices:desc");
        assertThat(PageCursor.decode(encoded, "devices:desc")).isEqualTo(new PageCursor("same", id));
        for (var scope : java.util.List.of("devices:asc", "uutes:desc"))
            assertThatThrownBy(() -> PageCursor.decode(encoded, scope)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> PageCursor.decode("v1.devices:asc.", "devices:asc")).isInstanceOf(ApiException.class);
    }
    @Test void retainsLegacyAscendingCursorsButRejectsThemForDescending() {
        var id = UUID.randomUUID();
        var old = PageCursor.encode("key", id);
        assertThat(PageCursor.decode(old, "devices:asc")).isEqualTo(new PageCursor("key", id));
        assertThatThrownBy(() -> PageCursor.decode(old, "devices:desc")).isInstanceOf(ApiException.class);
    }
}

